package dev.cmarco.weather

import dev.cmarco.weather.data.GeoResult
import dev.cmarco.weather.data.PlaceQuery
import dev.cmarco.weather.data.nameVariants
import dev.cmarco.weather.data.parsePlaceQuery
import dev.cmarco.weather.data.rankResults
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceSearchTest {
    @Test
    fun splitsRegionAfterComma() {
        assertEquals(PlaceQuery("York", "SC", true), parsePlaceQuery(" York,  SC "))
        assertEquals(PlaceQuery("Paris", "fr", true), parsePlaceQuery("Paris, fr"))
    }

    @Test
    fun recognisesRegionInLastWords() {
        assertEquals(PlaceQuery("york", "sc", false), parsePlaceQuery("york sc"))
        assertEquals(PlaceQuery("fort mill", "south carolina", false), parsePlaceQuery("fort mill south carolina"))
        assertEquals(PlaceQuery("charleston", "west virginia", false), parsePlaceQuery("charleston west virginia"))
        assertEquals(PlaceQuery("paris", "france", false), parsePlaceQuery("paris france"))
        assertEquals(PlaceQuery("london", "on", false), parsePlaceQuery("london on"))
        assertEquals(PlaceQuery("washington", "dc", false), parsePlaceQuery("washington dc"))
    }

    @Test
    fun leavesPlainNamesWhole() {
        assertEquals(PlaceQuery("york", null, false), parsePlaceQuery("york"))
        assertEquals(PlaceQuery("new york", null, false), parsePlaceQuery("new york"))
        assertEquals(PlaceQuery("kansas city", null, false), parsePlaceQuery("kansas city"))
        // The whole query is never taken as the region.
        assertEquals(PlaceQuery("georgia", null, false), parsePlaceQuery("georgia"))
    }

    @Test
    fun spellsOutAbbreviations() {
        assertEquals(listOf("ft mill", "Fort mill"), nameVariants("ft mill"))
        assertEquals(listOf("St. Louis", "Saint Louis"), nameVariants("St. Louis"))
        assertEquals(listOf("york"), nameVariants("york"))
    }

    private fun geo(id: Long, name: String, admin1: String?, cc: String, country: String, feature: String = "PPL") =
        GeoResult(id, name, 0.0, id.toDouble(), admin1, cc, country, feature)

    private val yorks = listOf(
        geo(1, "York", "England", "GB", "United Kingdom"),
        geo(2, "York", "Pennsylvania", "US", "United States"),
        geo(3, "Yorkdale", "South Carolina", "US", "United States"),
        geo(4, "York Airport", "South Carolina", "US", "United States", "AIRP"),
        geo(5, "York", "South Carolina", "US", "United States"),
    )

    @Test
    fun filtersByStateCodeAndPutsExactTownFirst() {
        assertEquals(listOf(5L, 3L, 4L), rankResults(yorks, "york", "sc").map { it.id })
        assertEquals(listOf(5L, 3L, 4L), rankResults(yorks, "york", "South Carolina").map { it.id })
    }

    @Test
    fun filtersByCountry() {
        assertEquals(listOf(1L), rankResults(yorks, "york", "uk").map { it.id })
        assertEquals(listOf(1L), rankResults(yorks, "york", "england").map { it.id })
        assertEquals(listOf(2L, 5L, 3L, 4L), rankResults(yorks, "york", "usa").map { it.id })
    }

    @Test
    fun keepsGeocoderOrderWithoutRegion() {
        assertEquals(listOf(1L, 2L, 5L, 3L, 4L), rankResults(yorks + yorks, "york", null).map { it.id })
    }

    @Test
    fun matchesProvincesAndAccents() {
        val results = listOf(
            geo(1, "London", "England", "GB", "United Kingdom"),
            geo(2, "London", "Ontario", "CA", "Canada"),
            geo(3, "Paris", "Île-de-France Region", "FR", "France"),
        )
        assertEquals(listOf(2L), rankResults(results, "london", "on").map { it.id })
        assertEquals(listOf(3L), rankResults(results, "paris", "fr").map { it.id })
        assertEquals(listOf(3L), rankResults(results, "paris", "ile de france").map { it.id })
    }

    @Test
    fun abbreviatedNamesCountAsExact() {
        val results = listOf(
            geo(1, "Mount Pleasant", "Australian Capital Territory", "AU", "Australia", "MT"),
            geo(2, "Mt. Pleasant", "South Carolina", "US", "United States"),
        )
        assertEquals(listOf(2L), rankResults(results, "mount pleasant", "sc").map { it.id })
        assertEquals(listOf(2L, 1L), rankResults(results, "mt pleasant", null).map { it.id })
    }
}
