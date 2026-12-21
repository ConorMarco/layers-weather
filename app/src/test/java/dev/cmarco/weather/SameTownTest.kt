package dev.cmarco.weather

import dev.cmarco.weather.data.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SameTownTest {
    // Fort Mill as a search result (town centre) and as a device fix a few km away.
    private val searched = Place("Fort Mill, SC", 35.0074, -80.9451)
    private val device = Place("Fort Mill, SC", 35.0450, -80.9100, device = true)
    private val chicago = Place("Chicago, IL", 41.85, -87.65)

    @Test
    fun movesStarredPlaceInSameTownToDeviceSpot() {
        val moved = listOf(chicago, searched).withStarMovedTo(device)
        assertEquals(listOf(chicago, device.copy(device = false)), moved)
    }

    @Test
    fun leavesStarsAloneWhenDeviceIsAlreadyOnAStar() {
        assertNull(listOf(searched).withStarMovedTo(searched.copy(lat = searched.lat + 0.001, device = true)))
    }

    @Test
    fun leavesStarsAloneForADifferentTown() {
        assertNull(listOf(chicago, searched).withStarMovedTo(Place("Rock Hill, SC", 34.92, -81.02, device = true)))
    }

    @Test
    fun leavesStarsAloneForAFarAwayTownWithTheSameName() {
        val farAway = Place("Fort Mill, SC", 33.0, -80.0, device = true)
        assertNull(listOf(searched).withStarMovedTo(farAway))
    }
}

class PickTownTest {
    private fun a(locality: String?, feature: String?) = dev.cmarco.weather.data.GeocodedAddress(locality, feature)

    @Test
    fun prefersTownLevelResultOverNearestFeature() {
        // What the geocoder returned near the Fort Mill / Rock Hill line.
        val results = listOf(
            a("Rock Hill", "Catawba River"),
            a("Fort Mill", "4400"),
            a("Fort Mill", "Fort Mill"),
            a(null, "York County"),
        )
        assertEquals("Fort Mill", dev.cmarco.weather.data.pickTown(results))
    }

    @Test
    fun otherwiseTakesTheMostCommonTown() {
        val results = listOf(a("Rock Hill", "Catawba River"), a("Fort Mill", "4400"), a("Fort Mill", "4404"))
        assertEquals("Fort Mill", dev.cmarco.weather.data.pickTown(results))
    }

    @Test
    fun tiesGoToTheNearest() {
        assertEquals("Rock Hill", dev.cmarco.weather.data.pickTown(listOf(a("Rock Hill", "1"), a("Fort Mill", "2"))))
        assertNull(dev.cmarco.weather.data.pickTown(listOf(a(null, "York County"))))
    }
}
