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

        assertEquals(9.1, w.currentTemp!!, 0.0)
        assertEquals(4.5, w.currentFeels!!, 0.0)
        assertEquals(13.0f, w.nowHour, 0.0f)
    }
}
