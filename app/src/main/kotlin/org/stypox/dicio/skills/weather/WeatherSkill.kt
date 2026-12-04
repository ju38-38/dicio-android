package org.stypox.dicio.skills.weather

import kotlinx.coroutines.flow.first
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.sentences.Sentences.Weather
import org.stypox.dicio.skills.weather.WeatherInfo.weatherDataStore
import org.stypox.dicio.util.ConnectionUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.util.Locale
import kotlin.math.roundToInt

class WeatherSkill(correspondingSkillInfo: SkillInfo, data: StandardRecognizerData<Weather>) :
    StandardRecognizerSkill<Weather>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Weather): SkillOutput {
        val prefs = ctx.android.weatherDataStore.data.first()
        val cityQuery = getCity(prefs, inputData) ?: return WeatherOutput.Failed(city = "")
        val language = ctx.locale.language.lowercase(Locale.getDefault())

        // find the coordinates of the place with the Open-Meteo geocoding service
        val place = findPlace(cityQuery, language)
            ?: return WeatherOutput.Failed(city = cityQuery)

        // Météo-France models (AROME + ARPEGE), served by Open-Meteo, always in metric units
        val weatherData = try {
            ConnectionUtils.getPageJson(
                WEATHER_API_URL +
                        "?latitude=" + place.getDouble("latitude") +
                        "&longitude=" + place.getDouble("longitude") +
                        "&current=temperature_2m,weather_code,wind_speed_10m,is_day" +
                        "&daily=temperature_2m_max,temperature_2m_min,precipitation_sum" +
                        "&timezone=auto&forecast_days=1&wind_speed_unit=ms"
            )
        } catch (_: FileNotFoundException) {
            return WeatherOutput.Failed(city = cityQuery)
        }

        val currentObject = weatherData.getJSONObject("current")
        val dailyObject = weatherData.optJSONObject("daily")

        val temp = currentObject.optDouble("temperature_2m")
        if (temp.isNaN()) {
            return WeatherOutput.Failed(city = cityQuery)
        }
        val weatherCode = currentObject.optInt("weather_code", -1)
        val isDay = currentObject.optInt("is_day", 1) != 0
        val tempMin = firstOrDefault(dailyObject?.optJSONArray("temperature_2m_min"), temp)
        val tempMax = firstOrDefault(dailyObject?.optJSONArray("temperature_2m_max"), temp)
        val rainToday = firstOrDefault(dailyObject?.optJSONArray("precipitation_sum"), 0.0)
        val french = language == "fr"

        val tempUnit = ResolvedTemperatureUnit.from(prefs)
        val tempConverted = tempUnit.convert(temp)
        return WeatherOutput.Success(
            city = place.optString("name", cityQuery),
            description = describeWeather(weatherCode, french) + describeRain(rainToday, french),
            iconUrl = ICON_BASE_URL + iconForWeatherCode(weatherCode, isDay) + ICON_FORMAT,
            temp = temp,
            tempMin = tempMin,
            tempMax = tempMax,
            tempString = ctx.parserFormatter
                ?.niceNumber(tempConverted.roundToInt().toDouble())?.speech(true)?.get()
                ?: (tempConverted.roundToInt().toString()),
            windSpeed = currentObject.optDouble("wind_speed_10m", 0.0),
            temperatureUnit = tempUnit,
            lengthUnit = ResolvedLengthUnit.from(prefs),
        )
    }

    private fun getCity(prefs: SkillSettingsWeather, inputData: Weather): String? {
        var city = when (inputData) {
            is Weather.Current -> inputData.where
        }

        // the speech recognizer may put time words in the place, e.g. "lyon aujourd'hui"
        city = city?.let { cleanPlace(it) }

        if (city.isNullOrEmpty()) {
            city = prefs.defaultCity.trim { ch -> ch <= ' ' }
        }

        if (city.isEmpty()) {
            city = ConnectionUtils.getPageJson(IP_INFO_URL).getString("city")
        }

        if (city.isNullOrEmpty()) {
            return null
        }
        return city
    }

    private fun cleanPlace(place: String): String {
        var result = " " + place.lowercase(Locale.getDefault()) + " "
        for (words in TIME_WORDS) {
            result = result.replace(" $words ", " ")
        }
        return result.trim().replace(Regex("\\s+"), " ")
    }

    private fun findPlace(query: String, language: String): JSONObject? {
        // French town names are often written with hyphens, e.g. "Saint-André-le-Gaz"
        val names = listOf(query, query.trim().replace(Regex("\\s+"), "-")).distinct()
        // look in France first, then everywhere
        for (countryFilter in listOf("&countryCode=FR", "")) {
            for (name in names) {
                val json = try {
                    ConnectionUtils.getPageJson(
                        GEOCODING_API_URL + "?count=1&language=" + language + countryFilter +
                                "&name=" + ConnectionUtils.urlEncode(name)
                    )
                } catch (_: FileNotFoundException) {
                    continue
                }
                val results = json.optJSONArray("results")
                if (results != null && results.length() > 0) {
                    return results.getJSONObject(0)
                }
            }
        }
        return null
    }

    private fun firstOrDefault(array: JSONArray?, default: Double): Double {
        if (array == null || array.length() == 0) {
            return default
        }
        val value = array.optDouble(0)
        return if (value.isNaN()) default else value
    }

    private fun describeWeather(code: Int, french: Boolean): String {
        return when (code) {
            0 -> if (french) "ciel dégagé" else "clear sky"
            1 -> if (french) "ciel peu nuageux" else "mainly clear"
            2 -> if (french) "ciel partiellement nuageux" else "partly cloudy"
            3 -> if (french) "ciel couvert" else "overcast"
            45, 48 -> if (french) "brouillard" else "fog"
            51, 53, 55 -> if (french) "bruine" else "drizzle"
            56, 57 -> if (french) "bruine verglaçante" else "freezing drizzle"
            61 -> if (french) "pluie faible" else "slight rain"
            63 -> if (french) "pluie modérée" else "moderate rain"
            65 -> if (french) "forte pluie" else "heavy rain"
            66, 67 -> if (french) "pluie verglaçante" else "freezing rain"
            71 -> if (french) "neige faible" else "slight snowfall"
            73 -> if (french) "neige modérée" else "moderate snowfall"
            75 -> if (french) "forte neige" else "heavy snowfall"
            77 -> if (french) "neige en grains" else "snow grains"
            80, 81 -> if (french) "averses de pluie" else "rain showers"
            82 -> if (french) "violentes averses" else "violent rain showers"
            85, 86 -> if (french) "averses de neige" else "snow showers"
            95 -> if (french) "orage" else "thunderstorm"
            96, 97, 99 -> if (french) "orage avec grêle" else "thunderstorm with hail"
            else -> if (french) "temps indéterminé" else "unknown weather"
        }
    }

    private fun describeRain(millimeters: Double, french: Boolean): String {
        if (millimeters < 0.1) {
            return if (french) ", pas de pluie prévue aujourd'hui" else ", no rain expected today"
        }
        return if (french) {
            String.format(Locale.FRENCH, ", %.1f millimètres de pluie prévus aujourd'hui", millimeters)
        } else {
            String.format(Locale.ENGLISH, ", %.1f millimeters of rain expected today", millimeters)
        }
    }

    private fun iconForWeatherCode(code: Int, isDay: Boolean): String {
        val icon = when (code) {
            0 -> "01"
            1 -> "02"
            2 -> "03"
            3 -> "04"
            45, 48 -> "50"
            51, 53, 55, 56, 57, 80, 81, 82 -> "09"
            61, 63, 65, 66, 67 -> "10"
            71, 73, 75, 77, 85, 86 -> "13"
            95, 96, 97, 99 -> "11"
            else -> "03"
        }
        return icon + (if (isDay) "d" else "n")
    }

    companion object {
        private const val IP_INFO_URL = "https://ipinfo.io/json"
        private const val WEATHER_API_URL = "https://api.open-meteo.com/v1/meteofrance"
        private const val GEOCODING_API_URL = "https://geocoding-api.open-meteo.com/v1/search"
        private const val ICON_BASE_URL = "https://openweathermap.org/img/wn/"
        private const val ICON_FORMAT = "@2x.png"
        private val TIME_WORDS = listOf(
            "aujourd'hui", "aujourd’hui", "aujourd hui", "maintenant", "actuellement",
            "en ce moment", "ce matin", "cet après-midi", "cet après midi", "ce soir", "dehors",
        )
    }
}
