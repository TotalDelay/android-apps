package com.david.radioonline.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BackupTest {
    private val small = Backup(listOf(
        Station("Techno Base", "http://a", "Germany", "DE", "dance,electronic", votes = 10, clicks = 5),
        Station("Radio Rock", "http://b", "Croatia", "HR", "rock", clicks = 50),
        Station("Club FM", "http://c", "Croatia", "HR", "techno,house", clicks = 100),
    ))

    @Test fun searchMatchesNameAndTags() {
        assertEquals(listOf("Club FM", "Techno Base"), small.search("techno").map { it.name })
        assertEquals(listOf("Radio Rock"), small.search("ROCK radio").map { it.name })
        assertTrue(small.search("  ").isEmpty())
    }

    @Test fun countriesAndByCountry() {
        val cs = small.countries()
        assertEquals("Croatia", cs.first().name); assertEquals(2, cs.first().count)
        assertEquals(listOf("Club FM", "Radio Rock"), small.byCountry(cs.first()).map { it.name })
    }

    @Test fun shippedAssetWorks() {
        val f = listOf("src/main/assets/stations.json", "app/src/main/assets/stations.json").map(::File).first { it.exists() }
        assertTrue(f.length() < 1_100_000)
        val b = Backup.parse(f.readText())
        assertTrue(b.stations.size > 2000)
        assertEquals(100, b.top().size)
        assertTrue(b.search("techno").size > 5)
        val hr = b.countries().first { it.name == "Croatia" }
        assertTrue(b.byCountry(hr).isNotEmpty())
        val ba = b.countries().matching("bosnia").single()
        assertTrue(b.byCountry(ba).size > 100)
        assertTrue(b.stations.count { it.lat != null } > 1000)
    }

    @Test fun searchInsideCountry() {
        val hr = small.byCountry(Country("Croatia", "HR", 2))
        assertEquals(listOf("Radio Rock"), hr.matchingText("rock").map { it.name })
        assertEquals(listOf("Club FM"), hr.matchingText("HOUSE club").map { it.name })
        assertEquals(2, hr.matchingText(" ").size)
    }

    @Test fun shortCountryNames() {
        assertEquals("UK", shortCountry("The United Kingdom Of Great Britain And Northern Ireland"))
        assertEquals("USA", shortCountry("The United States Of America"))
        assertEquals("Netherlands", shortCountry("The Netherlands"))
        assertEquals("Gambia", shortCountry("The Gambia"))
        assertEquals("Croatia", shortCountry("Croatia"))
    }

    @Test fun countrySearch() {
        val cs = listOf(Country("Croatia", "HR", 9), Country("Bosnia And Herzegovina", "BA", 141), Country("Germany", "DE", 300))
        assertEquals(listOf("Bosnia And Herzegovina"), cs.matching(" HERZ ").map { it.name })
        assertEquals(listOf("Croatia"), cs.matching("hr").map { it.name })
        assertEquals(3, cs.matching("").size)
        assertTrue(cs.matching("xyz").isEmpty())
    }
}
