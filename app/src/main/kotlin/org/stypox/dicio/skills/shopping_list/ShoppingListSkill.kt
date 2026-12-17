package org.stypox.dicio.skills.shopping_list

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.error.ExceptionUtils
import org.stypox.dicio.sentences.Sentences.ShoppingList
import org.stypox.dicio.skills.shopping_list.ShoppingListInfo.shoppingListDataStore
import java.util.Locale
import javax.net.ssl.SSLException

class ShoppingListSkill(
    correspondingSkillInfo: SkillInfo,
    data: StandardRecognizerData<ShoppingList>,
) : StandardRecognizerSkill<ShoppingList>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: ShoppingList): SkillOutput {
        val settings = ctx.android.shoppingListDataStore.data.first()
        if (settings.password.isEmpty()) {
            return ShoppingListOutput.NotConfigured
        }

        val list = CalDavTaskList(
            baseUrl = settings.url.ifBlank { ShoppingListInfo.DEFAULT_URL },
            username = settings.username.ifBlank { ShoppingListInfo.DEFAULT_USERNAME },
            password = settings.password,
            listName = settings.listName.ifBlank { ShoppingListInfo.DEFAULT_LIST_NAME },
            certificateSha256 = settings.certificateSha256
                .ifBlank { ShoppingListInfo.DEFAULT_CERTIFICATE_SHA256 },
        )

        return try {
            withContext(Dispatchers.IO) {
                when (inputData) {
                    is ShoppingList.Add -> add(list, inputData.item)
                    is ShoppingList.Read -> ShoppingListOutput.Content(list.openTasks())
                }
            }
        } catch (e: CalDavAuthException) {
            ShoppingListOutput.AuthFailed
        } catch (e: CalDavListNotFoundException) {
            ShoppingListOutput.ListNotFound(e.listName)
        } catch (e: Throwable) {
            if (ExceptionUtils.hasAssignableCause(e, CalDavCertificateException::class.java) ||
                (e is SSLException && e.cause is CalDavCertificateException)) {
                ShoppingListOutput.BadCertificate
            } else if (ExceptionUtils.isNetworkError(e)) {
                ShoppingListOutput.Unreachable
            } else {
                ShoppingListOutput.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private fun add(list: CalDavTaskList, captured: String?): SkillOutput {
        val items = splitItems(captured)
        if (items.isEmpty()) {
            return ShoppingListOutput.WhatToAdd
        }

        val existing = list.openTasks().map { it.trim().lowercase(Locale.FRENCH) }.toSet()
        val added = ArrayList<String>()
        val already = ArrayList<String>()
        for (item in items) {
            if (item.lowercase(Locale.FRENCH) in existing) {
                already.add(item)
            } else {
                list.addTask(item)
                added.add(item)
            }
        }
        return ShoppingListOutput.Added(added, already)
    }

    companion object {
        // French articles and partitives that are not part of the item name ("du lait" -> "lait")
        private val LEADING_WORDS = listOf(
            "du", "de la", "de l", "des", "de", "d", "un", "une", "le", "la", "les", "l",
            "encore", "aussi", "quelques", "un peu de", "un paquet de",
        ).sortedByDescending { it.length }

        fun splitItems(captured: String?): List<String> {
            if (captured.isNullOrBlank()) {
                return listOf()
            }
            return captured
                .replace("'", " ")
                .replace("’", " ")
                .split(",", " et ", " puis ")
                .map { cleanItem(it) }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase(Locale.FRENCH) }
        }

        private fun cleanItem(raw: String): String {
            var item = raw.trim().replace(Regex("\\s+"), " ")
            var changed = true
            while (changed) {
                changed = false
                for (word in LEADING_WORDS) {
                    if (item.lowercase(Locale.FRENCH).startsWith("$word ")) {
                        item = item.substring(word.length).trim()
                        changed = true
                        break
                    }
                }
            }
            return item.replaceFirstChar { it.titlecase(Locale.FRENCH) }
        }
    }
}
