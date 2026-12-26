package dev.cmarco.weather

import dev.cmarco.weather.data.WeatherApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ForecastParseTest {
    // forecast.json is a real Open-Meteo response captured on 2026-11-15 for New York.
    private val json = javaClass.getResource("/forecast.json")!!.readText()

    @Test
    fun parsesThreeDaysWithHourlyData() {
        val w = WeatherApi.parseForecast(json, fahrenheit = false)

        assertEquals(
            listOf("2026-11-14", "2026-11-15", "2026-11-16").map(LocalDate::parse),
            w.days.map { it.date },
        )
        assertEquals(listOf(6.9, 9.5, 7.3), w.days.map { it.high })
        assertEquals(listOf(2.6, 2.0, 0.6), w.days.map { it.low })
        assertEquals(-0.7, w.days[0].feelsLow!!, 0.0)
        assertEquals(3, w.days[0].precipProb)
        assertTrue(w.days.all { d -> d.hourly.size == 24 && d.hourly.all { it != null } })
        assertEquals(3.5, w.days[0].hourly[0]!!, 0.0)

        assertEquals(1, w.todayIndex)
        assertEquals(9.1, w.currentTemp!!, 0.0)
        assertEquals(4.5, w.currentFeels!!, 0.0)
        assertEquals(13.0f, w.nowHour, 0.0f)
    }

    @Test
    fun parsesWeekEitherSideAndFindsToday() {
        // forecast-week.json: real response captured 2026-11-21 10:15 (New York) with 8 days each side.
        val w = WeatherApi.parseForecast(javaClass.getResource("/forecast-week.json")!!.readText(), fahrenheit = false)

        assertEquals(17, w.days.size)
        assertEquals(8, w.todayIndex)
        assertEquals(LocalDate.parse("2026-11-13"), w.days.first().date)
        assertEquals(LocalDate.parse("2026-11-21"), w.days[w.todayIndex].date)
        assertEquals(LocalDate.parse("2026-11-29"), w.days.last().date)
        assertEquals(18.1, w.days[w.todayIndex].high!!, 0.0)
        assertEquals(71, w.days[0].precipProb)
        assertEquals(10.6, w.days[w.todayIndex].hourly[0]!!, 0.0)
        assertEquals(10.25f, w.nowHour, 0.0f)
    }

    @Test
    fun parsesHourlyPrecipitationWhenPresent() {
        val root = org.json.JSONObject(json)
        val hourly = root.getJSONObject("hourly")
        val n = hourly.getJSONArray("time").length()
        hourly.put("precipitation_probability", org.json.JSONArray(List(n) { it % 101 }))
        hourly.put("precipitation", org.json.JSONArray(List(n) { it * 0.1 }))
        val w = WeatherApi.parseForecast(root.toString(), fahrenheit = false)

        assertEquals(0.0, w.days[0].hourlyPrecipProb[0]!!, 1e-9)
        assertEquals(25.0, w.days[1].hourlyPrecipProb[1]!!, 1e-9)
        assertEquals(2.5, w.days[1].hourlyPrecip[1]!!, 1e-9)
        // Older captures without hourly precipitation parse to nulls.
        assertTrue(WeatherApi.parseForecast(json, fahrenheit = false).days.all { d -> d.hourlyPrecipProb.all { it == null } })
    }

    @Test(expected = java.io.IOException::class)
    fun rejectsForecastWithoutTomorrow() {
        val json = org.json.JSONObject(javaClass.getResource("/forecast.json")!!.readText())
        json.getJSONObject("current").put("time", "2026-11-16T09:00") // last day in the file
        WeatherApi.parseForecast(json.toString(), fahrenheit = false)
    }
}

class PlaceNamesTest {
    @Test
    fun usPlacesUseStateCode() {
        assertEquals("Boulder, CO", dev.cmarco.weather.data.placeLabel("Boulder", "Colorado", "US"))
        assertEquals("Washington, DC", dev.cmarco.weather.data.placeLabel("Washington", "District of Columbia", "us"))
        assertEquals("Denver", dev.cmarco.weather.data.placeLabel("Denver", null, "US"))
    }

    @Test
    fun internationalPlacesUseCountry() {
        java.util.Locale.setDefault(java.util.Locale.US)
        assertEquals("Paris, France", dev.cmarco.weather.data.placeLabel("Paris", "Île-de-France", "FR"))
        assertEquals("Chicago, Mexico", dev.cmarco.weather.data.placeLabel("Chicago", "Jalisco", "MX"))
    }

    @Test
    fun relabelsOldNames() {
        java.util.Locale.setDefault(java.util.Locale.US)
        assertEquals("Atlanta, GA", dev.cmarco.weather.data.relabel("Atlanta, Georgia, US"))
        assertEquals("Chicago, Mexico", dev.cmarco.weather.data.relabel("Chicago, Jalisco, MX"))
        assertEquals("Washington", dev.cmarco.weather.data.relabel("Washington"))
        assertEquals("Atlanta, GA", dev.cmarco.weather.data.relabel("Atlanta, GA"))
    }
}
