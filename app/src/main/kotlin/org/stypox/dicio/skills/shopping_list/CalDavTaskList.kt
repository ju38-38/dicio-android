package org.stypox.dicio.skills.shopping_list

import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import javax.xml.parsers.DocumentBuilderFactory

/** The server answered, but refused the user name or password. */
class CalDavAuthException : IOException("authentication refused")

/** The server certificate does not match the fingerprint configured by the user. */
class CalDavCertificateException(message: String) : CertificateException(message)

/** No task list with the configured name was found on the server. */
class CalDavListNotFoundException(val listName: String) : IOException("list not found: $listName")

/**
 * A minimal CalDAV client, just enough to read the open tasks of one task list (VTODO) and to add
 * new tasks to it. Tested against the CalDAV server of Synology Calendar.
 */
class CalDavTaskList(
    baseUrl: String,
    private val username: String,
    private val password: String,
    private val listName: String,
    certificateSha256: String,
) {
    private val baseUrl: HttpUrl = baseUrl.trim().let { if (it.endsWith("/")) it else "$it/" }
        .toHttpUrl()
    private val client: OkHttpClient = buildClient(normalizeFingerprint(certificateSha256))

    /** Returns the summaries of the tasks that are not completed yet, in server order. */
    fun openTasks(): List<String> {
        val collection = findCollection()
        return readTodos(collection)
            .filter { !it.completed }
            .map { it.summary }
            .filter { it.isNotBlank() }
    }

    /** Adds a new task with the given summary to the list. */
    fun addTask(summary: String) {
        val collection = findCollection()
        val uid = UUID.randomUUID().toString()
        val now = icalUtcFormat().format(Date())
        val ics = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//Dicio Julien//Liste de courses//FR",
            "BEGIN:VTODO",
            "UID:$uid",
            "DTSTAMP:$now",
            "CREATED:$now",
            "LAST-MODIFIED:$now",
            "SUMMARY:${escapeIcal(summary)}",
            "STATUS:NEEDS-ACTION",
            "END:VTODO",
            "END:VCALENDAR",
            "",
        ).joinToString("\r\n")

        val request = Request.Builder()
            .url(collection.newBuilder().addPathSegment("$uid.ics").build())
            .header("Authorization", Credentials.basic(username, password, Charsets.UTF_8))
            .header("If-None-Match", "*")
            .put(ics.toRequestBody(ICAL_MEDIA_TYPE))
            .build()
        client.newCall(request).execute().use { response ->
            checkAuth(response.code)
            if (response.code !in 200..299) {
                throw IOException("PUT failed with HTTP ${response.code}")
            }
        }
    }

    private fun findCollection(): HttpUrl {
        val cacheKey = "$baseUrl|$username|$listName"
        CACHE[cacheKey]?.let { return it }

        // 1. the configured address is usually the calendar home, containing the task lists
        findCollectionIn(baseUrl)?.let { CACHE[cacheKey] = it; return it }

        // 2. otherwise follow the standard discovery: principal -> calendar home
        val principal = propfindHref(baseUrl, "<d:current-user-principal/>",
            "DAV:", "current-user-principal")
        val home = propfindHref(principal ?: baseUrl,
            "<c:calendar-home-set/>", CALDAV_NS, "calendar-home-set")
        if (home != null) {
            findCollectionIn(home)?.let { CACHE[cacheKey] = it; return it }
        }
        throw CalDavListNotFoundException(listName)
    }

    private fun findCollectionIn(home: HttpUrl): HttpUrl? {
        val body = """<?xml version="1.0" encoding="utf-8"?>
            |<d:propfind xmlns:d="DAV:" xmlns:c="$CALDAV_NS">
            |  <d:prop><d:displayname/><d:resourcetype/></d:prop>
            |</d:propfind>""".trimMargin()
        val document = propfind(home, depth = "1", body) ?: return null

        val wanted = listName.trim().lowercase(Locale.ROOT)
        var bySegment: HttpUrl? = null
        for (response in document.childrenNamed("DAV:", "response")) {
            val href = response.firstText("DAV:", "href") ?: continue
            val isCalendar = response.childrenNamed("DAV:", "resourcetype")
                .any { it.childrenNamed(CALDAV_NS, "calendar").isNotEmpty() }
            if (!isCalendar) continue

            val url = home.resolve(href) ?: continue
            val displayName = response.firstText("DAV:", "displayname")
                ?.trim()?.lowercase(Locale.ROOT)
            if (displayName == wanted) {
                return url
            }
            val lastSegment = url.pathSegments.lastOrNull { it.isNotEmpty() }
                ?.lowercase(Locale.ROOT)
            if (lastSegment == wanted) {
                bySegment = url
            }
        }
        return bySegment
    }

    private fun propfindHref(url: HttpUrl, prop: String, ns: String, propName: String): HttpUrl? {
        val body = """<?xml version="1.0" encoding="utf-8"?>
            |<d:propfind xmlns:d="DAV:" xmlns:c="$CALDAV_NS"><d:prop>$prop</d:prop></d:propfind>"""
            .trimMargin()
        val document = propfind(url, depth = "0", body) ?: return null
        val href = document.childrenNamed(ns, propName).firstOrNull()
            ?.firstText("DAV:", "href") ?: return null
        return url.resolve(href)
    }

    private fun readTodos(collection: HttpUrl): List<Todo> {
        val body = """<?xml version="1.0" encoding="utf-8"?>
            |<c:calendar-query xmlns:d="DAV:" xmlns:c="$CALDAV_NS">
            |  <d:prop><d:getetag/><c:calendar-data/></d:prop>
            |  <c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VTODO"/></c:comp-filter></c:filter>
            |</c:calendar-query>""".trimMargin()
        val request = Request.Builder()
            .url(collection)
            .header("Authorization", Credentials.basic(username, password, Charsets.UTF_8))
            .header("Depth", "1")
            .method("REPORT", body.toRequestBody(XML_MEDIA_TYPE))
            .build()
        val document = client.newCall(request).execute().use { response ->
            checkAuth(response.code)
            if (response.code != 207) {
                null
            } else {
                parseXml(response.body.string())
            }
        }

        if (document != null) {
            return document.childrenNamed(CALDAV_NS, "calendar-data")
                .flatMap { parseTodos(it.textContent ?: "") }
        }

        // fallback for servers that do not support calendar-query: list and fetch each object
        val listing = propfind(collection, depth = "1",
            """<?xml version="1.0" encoding="utf-8"?>
            |<d:propfind xmlns:d="DAV:"><d:prop><d:getetag/></d:prop></d:propfind>"""
                .trimMargin()) ?: return listOf()
        return listing.childrenNamed("DAV:", "href")
            .mapNotNull { it.textContent?.trim() }
            .filter { it.endsWith(".ics") }
            .mapNotNull { collection.resolve(it) }
            .flatMap { url ->
                val get = Request.Builder()
                    .url(url)
                    .header("Authorization", Credentials.basic(username, password, Charsets.UTF_8))
                    .build()
                client.newCall(get).execute().use { response ->
                    checkAuth(response.code)
                    if (response.isSuccessful) parseTodos(response.body.string()) else listOf()
                }
            }
    }

    private fun propfind(url: HttpUrl, depth: String, body: String): Element? {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", Credentials.basic(username, password, Charsets.UTF_8))
            .header("Depth", depth)
            .method("PROPFIND", body.toRequestBody(XML_MEDIA_TYPE))
            .build()
        return client.newCall(request).execute().use { response ->
            checkAuth(response.code)
            if (response.code != 207) null else parseXml(response.body.string())
        }
    }

    private fun checkAuth(code: Int) {
        if (code == 401 || code == 403) {
            throw CalDavAuthException()
        }
    }

    private data class Todo(val summary: String, val completed: Boolean)

    private fun parseTodos(ics: String): List<Todo> {
        // unfold lines (RFC 5545: a line starting with a space or tab continues the previous one)
        val lines = ics.replace("\r\n", "\n").replace(Regex("\n[ \t]"), "").split("\n")
        val todos = ArrayList<Todo>()
        var inTodo = false
        var summary = ""
        var completed = false
        for (line in lines) {
            val name = line.substringBefore(':').substringBefore(';').uppercase(Locale.ROOT)
            val value = line.substringAfter(':', "")
            when {
                line.equals("BEGIN:VTODO", ignoreCase = true) -> {
                    inTodo = true; summary = ""; completed = false
                }
                line.equals("END:VTODO", ignoreCase = true) -> {
                    if (inTodo) todos.add(Todo(summary, completed))
                    inTodo = false
                }
                !inTodo -> {}
                name == "SUMMARY" -> summary = unescapeIcal(value)
                name == "STATUS" -> if (value.trim().equals("COMPLETED", ignoreCase = true) ||
                    value.trim().equals("CANCELLED", ignoreCase = true)) completed = true
                name == "COMPLETED" -> completed = true
            }
        }
        return todos
    }

    private fun buildClient(fingerprint: String): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)

        if (fingerprint.isNotEmpty()) {
            // trust exactly one certificate, identified by its SHA-256 fingerprint: this is how a
            // self-signed NAS certificate can be used safely
            val trustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    throw CertificateException("client certificates are not supported")
                }

                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    val leaf = chain?.firstOrNull()
                        ?: throw CalDavCertificateException("empty certificate chain")
                    val actual = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                        .joinToString("") { "%02x".format(it) }
                    if (actual != fingerprint) {
                        throw CalDavCertificateException("unexpected certificate $actual")
                    }
                }

                override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
            }
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf(trustManager), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustManager)
            // the pinned certificate is already verified, its name does not need to match the
            // address (a NAS is usually reached by IP address)
            builder.hostnameVerifier { _, _ -> true }
        } else {
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            factory.init(null as KeyStore?)
            val trustManager = factory.trustManagers.filterIsInstance<X509TrustManager>().first()
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf(trustManager), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustManager)
            builder.hostnameVerifier(HttpsURLConnection.getDefaultHostnameVerifier())
        }
        return builder.build()
    }

    companion object {
        private const val CALDAV_NS = "urn:ietf:params:xml:ns:caldav"
        private val XML_MEDIA_TYPE = "application/xml; charset=utf-8".toMediaType()
        private val ICAL_MEDIA_TYPE = "text/calendar; charset=utf-8".toMediaType()

        // remembers where the task list was found, to avoid looking for it at every request
        private val CACHE = HashMap<String, HttpUrl>()

        fun normalizeFingerprint(fingerprint: String): String =
            fingerprint.lowercase(Locale.ROOT).filter { it in '0'..'9' || it in 'a'..'f' }

        private fun icalUtcFormat() = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }

        private fun escapeIcal(text: String): String = text
            .replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,")
            .replace("\n", "\\n")

        private fun unescapeIcal(text: String): String = text
            .replace("\\n", "\n")
            .replace("\\N", "\n")
            .replace("\\,", ",")
            .replace("\\;", ";")
            .replace("\\\\", "\\")

        private fun parseXml(xml: String): Element {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            return factory.newDocumentBuilder()
                .parse(InputSource(StringReader(xml)))
                .documentElement
        }

        /** All descendants (at any depth) with the given namespace and local name. */
        private fun Element.childrenNamed(ns: String, localName: String): List<Element> {
            val nodes = getElementsByTagNameNS(ns, localName)
            return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
        }

        private fun Element.firstText(ns: String, localName: String): String? =
            childrenNamed(ns, localName).firstOrNull()?.textContent
    }
}
