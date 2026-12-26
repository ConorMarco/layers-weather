package dev.cmarco.weather.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.util.Locale

data class Place(val name: String, val lat: Double, val lon: Double, val device: Boolean = false)

data class DayWeather(
    val date: LocalDate,
    val high: Double?,
    val low: Double?,
    val feelsHigh: Double?,
    val feelsLow: Double?,
    val precip: Double?,
    val precipProb: Int?,
    val code: Int?,
    /** Temperature for local hours 0..23; null where the API has no value. */
    val hourly: List<Double?>,
    /** Chance of precipitation (0..100) in the hour ending at local hours 0..23; null where missing. */
    val hourlyPrecipProb: List<Double?> = List(24) { null },
    /** Precipitation (rain, showers and snow as water) in the same hours as [hourlyPrecipProb]. */
    val hourlyPrecip: List<Double?> = List(24) { null },
)

data class Weather(
    /** Consecutive days in the place's timezone, oldest first. */
    val days: List<DayWeather>,
    /** Index of today in [days]; there is always at least one day either side of it. */
    val todayIndex: Int,
    val currentTemp: Double?,
    val currentFeels: Double?,
    val currentCode: Int?,
    /** Local time of day at the place, in fractional hours. */
    val nowHour: Float,
    val fahrenheit: Boolean,
)

object WeatherApi {
    /**
     * Days fetched either side of today: the day cards scroll 6 days each way (beyond that they
     * show end cards, not weather). Also gives the chart tomorrow's midnight end.
     */
    const val DAYS_EACH_SIDE = 6

    fun forecastUrl(lat: Double, lon: Double, fahrenheit: Boolean): String {
        val units = if (fahrenheit) "&temperature_unit=fahrenheit&precipitation_unit=inch" else ""
        return "https://api.open-meteo.com/v1/forecast" +
            "?latitude=${coord(lat)}&longitude=${coord(lon)}" +
            "&daily=temperature_2m_max,temperature_2m_min,apparent_temperature_max," +
            "apparent_temperature_min,precipitation_sum,precipitation_probability_max,weather_code" +
            "&hourly=temperature_2m,precipitation_probability,precipitation" +
            "&current=temperature_2m,apparent_temperature,weather_code" +
            "&past_days=$DAYS_EACH_SIDE&forecast_days=${DAYS_EACH_SIDE + 1}&timezone=auto" + units
    }

    fun fetch(place: Place, fahrenheit: Boolean): Weather =
        parseForecast(httpGet(forecastUrl(place.lat, place.lon, fahrenheit)), fahrenheit)

    fun parseForecast(json: String, fahrenheit: Boolean): Weather {
        val root = JSONObject(json)
        val daily = root.getJSONObject("daily")
        val dates = daily.getJSONArray("time")
        val current = root.getJSONObject("current")
        val now = current.getString("time") // 2026-11-15T13:00, local to the place
        val todayIndex = (0 until dates.length()).firstOrNull { dates.getString(it) == now.substring(0, 10) }
        if (todayIndex == null || todayIndex < 1 || todayIndex > dates.length() - 2) {
            throw IOException("Forecast doesn't cover yesterday through tomorrow")
        }

        val hourlyByDate = HashMap<String, Array<Double?>>()
        val hourly = root.getJSONObject("hourly")
        val times = hourly.getJSONArray("time")
        val temps = hourly.getJSONArray("temperature_2m")
        val probs = hourly.optJSONArray("precipitation_probability")
        val probByDate = HashMap<String, Array<Double?>>()
        val precips = hourly.optJSONArray("precipitation")
        val precipByDate = HashMap<String, Array<Double?>>()
        for (i in 0 until times.length()) {
            val t = times.getString(i) // 2026-11-14T05:00
            val hour = t.substring(11, 13).toInt()
            hourlyByDate.getOrPut(t.substring(0, 10)) { arrayOfNulls(24) }[hour] = temps.dbl(i)
            if (probs != null) probByDate.getOrPut(t.substring(0, 10)) { arrayOfNulls(24) }[hour] = probs.dbl(i)
            if (precips != null) precipByDate.getOrPut(t.substring(0, 10)) { arrayOfNulls(24) }[hour] = precips.dbl(i)
        }

        val days = (0 until dates.length()).map { i ->
            val date = dates.getString(i)
            DayWeather(
                date = LocalDate.parse(date),
                high = daily.getJSONArray("temperature_2m_max").dbl(i),
                low = daily.getJSONArray("temperature_2m_min").dbl(i),
                feelsHigh = daily.getJSONArray("apparent_temperature_max").dbl(i),
                feelsLow = daily.getJSONArray("apparent_temperature_min").dbl(i),
                precip = daily.getJSONArray("precipitation_sum").dbl(i),
                precipProb = daily.getJSONArray("precipitation_probability_max").dbl(i)?.toInt(),
                code = daily.getJSONArray("weather_code").dbl(i)?.toInt(),
                hourly = hourlyByDate[date]?.toList() ?: List(24) { null },
                hourlyPrecipProb = probByDate[date]?.toList() ?: List(24) { null },
                hourlyPrecip = precipByDate[date]?.toList() ?: List(24) { null },
            )
        }

        return Weather(
            days = days,
            todayIndex = todayIndex,
            currentTemp = current.dbl("temperature_2m"),
            currentFeels = current.dbl("apparent_temperature"),
            currentCode = current.dbl("weather_code")?.toInt(),
            nowHour = now.substring(11, 13).toInt() + now.substring(14, 16).toInt() / 60f,
            fahrenheit = fahrenheit,
        )
    }

    /** Searches by name, understanding "York, SC", "york sc", "paris france", "ft mill" and the like. */
    fun search(query: String): List<Place> {
        val parsed = parsePlaceQuery(query)
        if (parsed.within != null) {
            val found = searchName(parsed.name, parsed.within)
            // A region the user typed after a comma is meant; one guessed from the last word may
            // really be part of the name, so fall back to searching for the whole query.
            if (found.isNotEmpty() || parsed.explicit) return found
        }
        return searchName(query.trim(), null)
    }

    private fun searchName(name: String, within: String?): List<Place> {
        val results = nameVariants(name).flatMap { geocode(it) }
        return rankResults(results, name, within).take(8).map { it.toPlace() }
    }

    private fun geocode(name: String): List<GeoResult> {
        val q = URLEncoder.encode(name, "UTF-8")
        val lang = Locale.getDefault().language
        return parseGeoResults(
            httpGet("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=100&language=$lang")
        )
    }

    private fun coord(v: Double) = String.format(Locale.US, "%.4f", v)

    private fun JSONArray.dbl(i: Int): Double? = if (isNull(i)) null else getDouble(i)
    private fun JSONObject.dbl(key: String): Double? = if (isNull(key)) null else getDouble(key)

    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        try {
            if (conn.responseCode !in 200..299) throw IOException("Server returned ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}

/** WMO weather interpretation code -> (emoji, short description). */
fun describeWeather(code: Int?): Pair<String, String> = when (code) {
    0 -> "☀️" to "Clear"
    1 -> "🌤️" to "Mostly clear"
    2 -> "⛅" to "Partly cloudy"
    3 -> "☁️" to "Overcast"
    45, 48 -> "🌫️" to "Fog"
    51, 53, 55 -> "🌦️" to "Drizzle"
    56, 57 -> "🌧️" to "Freezing drizzle"
    61, 63, 65 -> "🌧️" to "Rain"
    66, 67 -> "🌧️" to "Freezing rain"
    71, 73, 75, 77 -> "🌨️" to "Snow"
    80, 81, 82 -> "🌦️" to "Showers"
    85, 86 -> "🌨️" to "Snow showers"
    95, 96, 99 -> "⛈️" to "Thunderstorm"
    else -> "🌡️" to "—"
}
