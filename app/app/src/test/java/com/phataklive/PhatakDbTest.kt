package com.phataklive

import com.phataklive.data.Geo
import com.phataklive.data.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhatakDbTest {
    private val db = RailDb.db

    @Test fun expressesThatDoNotStopAreKnownAtTheStationsTheyRunPast() {
        // 13053 is listed at Khana and then Bolpur only, and runs past Guskara in between
        val at = db.trainsAt("GKH").single { it.first.trainNo == "13053" }
        assertEquals(0, at.first.halt)
        val run = db.route("13053").second
        val codes = run.map { it.code }
        assertTrue(codes.indexOf("KAN") < codes.indexOf("GKH") && codes.indexOf("GKH") < codes.indexOf("BHP"))
        assertTrue("all trains past Guskara", db.trainsAt("GKH").size > 100)
    }

    @Test fun everyTrainIsListedOncePerStation() {
        for (code in listOf("GKH", "BWN", "BDC", "MTJ")) {
            val twice = db.trainsAt(code).groupBy { it.first.trainNo to it.first.seq }.filter { it.value.size > 1 }
            assertTrue("$code $twice", twice.isEmpty())
        }
    }

    @Test fun haltOverMidnightLeavesTheNextDay() {
        // 04520 arrives at Rajpura 23:50 and leaves 00:07: the run to the next station is minutes, not a day
        val (self, _, next) = db.trainsAt("RPJ").single { it.first.trainNo == "04520" }
        assertEquals(17, self.depAbs - self.arrAbs)
        assertTrue(next!!.arrAbs - self.depAbs in 1..120)
        for (code in listOf("RPJ", "UMBY", "MB", "MBWC", "LLP", "RGV", "BZA")) for ((s, p, n) in db.trainsAt(code)) {
            p?.let { assertTrue("${s.trainNo} into $code", s.arrAbs - it.depAbs in 0..900) }
            n?.let { assertTrue("${s.trainNo} out of $code", it.arrAbs - s.depAbs in 0..900) }
        }
    }

    @Test fun routesRunForwardInTimeWithoutJumps() {
        for (no in listOf("13053", "12301", "12951", "04520", "22503")) {
            val run = db.route(no).second
            assertTrue(no, run.size > 2)
            run.zipWithNext { a, b ->
                assertTrue("$no ${a.code}-${b.code}", b.arrAbs >= a.depAbs && a.depAbs >= a.arrAbs)
                assertTrue("$no ${a.code}-${b.code} ${Geo.km(a.pos, b.pos)} km", Geo.km(a.pos, b.pos) < 160)
            }
        }
    }

    @Test fun findsStationsAndTrainsWithMistakes() {
        assertEquals("Guskara", db.findStations("guskra").first().name)
        assertEquals("GKH", db.nearbyStations(LatLng(23.4906, 87.7336), 5.0).first().code)
        assertEquals("13053", db.findTrain("১৩০৫৩", null)!!.no)
        assertNotNull(db.findTrain(null, "kulik express"))
        assertEquals(null, db.findTrain(null, "qqqqzzzz"))
    }
}
