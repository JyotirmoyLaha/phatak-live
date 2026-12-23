package com.phataklive

import com.phataklive.data.Clock
import com.phataklive.data.Gate
import com.phataklive.data.GateStore
import com.phataklive.data.LatLng
import com.phataklive.gate.GateEngine
import com.phataklive.net.GoogleMaps
import com.phataklive.search.LiveSearch
import com.phataklive.update.UpdateChecker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

class SmallPartsTest {
    @get:Rule val tmp = TemporaryFolder()
    @After fun resetClock() = Clock.sync(System.currentTimeMillis() / 1000)

    @Test fun gateNames() {
        for (n in listOf("LC gate no 24", "Railway LC gate no - 4/B/T", "L.C. 12", "LC-24", "LC", "Rail Phatak", "Kalna Gate Railway Level Crossing",
            "Hanuman Mandir Railway Crossing", "railway gate", "রেল গেট", "রেলগেট", "रेलवे फाटक", "लेवल क्रॉसिंग 24")) assertTrue(n, GoogleMaps.isGateName(n))
        for (n in listOf("LC Gupta Dental Clinic", "LC Waikiki", "Dr. Phatak Hospital", "Railway Gate Rd", "Gateway Hotel", "Curzon Gate Bus Stop",
            "New Delhi Railway Station Gate No. 2", "Diva Junction", "Birla preschool near phatak",
            "New flyover Talit railway crossing initiative", "Railway Crossing Underpass", "Rail Phatak Over Bridge")) assertFalse(n, GoogleMaps.isGateName(n))
    }

    private fun gate(name: String, lat: Double, id: String? = null) = Gate(name, LatLng(lat, 87.0), id, "maps")

    @Test fun gatesAreKeptOnThePhone() {
        val f = tmp.newFolder().resolve("gates.json")
        var day = 1000L
        GateStore(f) { day }.apply { add(listOf(gate("A", 23.0, "id1"), gate("B", 23.5))); add(emptyList()) }
        val again = GateStore(f) { day }
        assertEquals(listOf(gate("A", 23.0, "id1")), again.near(LatLng(23.0, 87.0), 10.0))
        again.add(listOf(gate("A renamed", 23.0002)))
        assertEquals(listOf("A renamed"), again.near(LatLng(23.0, 87.0), 10.0).map { it.name })
        day += 91
        assertTrue("not listed for 3 months", GateStore(f) { day }.near(LatLng(23.0, 87.0), 500.0).isEmpty())
        f.writeText("[{\"name\":")
        assertTrue("damaged file", GateStore(f) { day }.near(LatLng(23.0, 87.0), 500.0).isEmpty())
    }

    @Test fun wrongPhoneClockIsCorrected() {
        val real = System.currentTimeMillis() / 1000
        Clock.sync(real + 5); assertTrue(Clock.now() - real in 0..2)
        Clock.sync(real - 1200); assertTrue(real - 1200 - Clock.now() in -2..0)
    }

    private fun at(d: LocalDate, h: Int) = d.atTime(h, 0).atZone(GateEngine.IST).toEpochSecond()

    @Test fun trainRunsToShow() {
        val wed = LocalDate.of(2026, 12, 23)
        val sundayOnly = 1 shl 6
        // a weekly train is found on every day of the week
        assertEquals(listOf(wed.plusDays(4)), LiveSearch.trainRuns(sundayOnly, 600, 1200, at(wed, 12)))
        // daily, 22:00 to 08:00: at noon yesterday's run may still be coming, late; tonight's is next
        assertEquals(listOf(wed.minusDays(1), wed), LiveSearch.trainRuns(127, 1320, 1920, at(wed, 12)))
        // on the way by the timetable comes first
        assertEquals(wed, LiveSearch.trainRuns(127, 600, 1200, at(wed, 12)).first())
        assertTrue(LiveSearch.trainRuns(0, 600, 1200, at(wed, 12)).isEmpty())
    }

    @Test fun versions() {
        assertTrue(UpdateChecker.isNewer("1.10", "1.9")); assertTrue(UpdateChecker.isNewer("1.4.4", "1.4.3"))
        assertFalse(UpdateChecker.isNewer("1.4.4", "1.4.4")); assertFalse(UpdateChecker.isNewer("junk", "1.4.4"))
    }
}
