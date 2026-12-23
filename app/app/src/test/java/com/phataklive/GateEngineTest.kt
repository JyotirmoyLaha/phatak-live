package com.phataklive

import com.phataklive.data.Gate
import com.phataklive.data.GateState
import com.phataklive.data.LatLng
import com.phataklive.data.LiveDeparture
import com.phataklive.data.TimeSource
import com.phataklive.gate.GateEngine
import com.phataklive.gate.GateEngine.LiveBoard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GateEngineTest {
    private val db = RailDb.db
    private val engine = GateEngine(db)
    private val guskara = Gate("LC 4/B/T", LatLng(23.49367, 87.73299), null, "maps")
    private val user = LatLng(23.4906, 87.7376)
    private val day = LocalDate.of(2026, 12, 23)
    private fun at(h: Int, m: Int) = day.atTime(h, m).atZone(GateEngine.IST).toEpochSecond()

    private fun row(no: String?, name: String, sched: Long?, est: Long, pos: LatLng? = null, seen: Long? = null) =
        LiveDeparture(no, name, est, sched, true, null, pos, seen)

    /** the scheduled time train [no] calls at or passes station [code] today */
    private fun sched(no: String, code: String) =
        day.atStartOfDay(GateEngine.IST).toEpochSecond() + db.route(no).second.first { it.code == code }.let { it.depAbs % 1440 } * 60L

    /** a time today when only one train is due within half an hour, and that train */
    private fun lonely(): Pair<Long, com.phataklive.data.GatePass> {
        for (m in 0 until 1440 step 5) {
            val now = at(m / 60, m % 60)
            val g = engine.gateStatus(guskara, user, emptyMap(), now)
            if (g.state == GateState.MAYBE_CLOSED && g.window.size == 1 && now in g.window[0].closeEpochSec..g.window[0].openEpochSec) return now to g.window[0]
        }
        error("no quiet moment")
    }

    @Test fun trainsThatDoNotStopCloseTheGate() {
        val nos = (0..21 step 3).flatMap { h -> engine.gateStatus(guskara, user, emptyMap(), at(h, 0)).passes }.map { it.trainNo }.toSet()
        assertTrue("13053" in nos)
        assertTrue("$nos", nos.size > 60)
    }

    @Test fun onlyTheTimetableSaysMayBeClosed_liveDataSaysClosed() {
        val (now, p) = lonely()
        val stop = db.route(p.trainNo).second.filter { it.halt > 0 }
            .minByOrNull { com.phataklive.data.Geo.km(it.pos, guskara.pos) }!!
        val due = p.passEpochSec + (sched(p.trainNo, stop.code) - p.passEpochSec).mod(86_400L).let { if (it > 43_200) it - 86_400 else it }
        fun boards(delay: Long, fetched: Long = now) = mapOf(stop.code to LiveBoard(fetched, listOf(row(p.trainNo, p.trainName, due, due + delay))))

        val onTime = engine.gateStatus(guskara, user, boards(0), now)
        assertEquals(GateState.CLOSED, onTime.state)
        assertTrue("CLOSED always carries the LIVE tag", onTime.verified)
        assertEquals(TimeSource.LIVE, onTime.passes.single { it.trainNo == p.trainNo }.timeSource)

        // running two hours late: this train does not keep the gate down now
        val late = engine.gateStatus(guskara, user, boards(7200), now)
        assertFalse(late.state == GateState.CLOSED)
        assertEquals(120, late.passes.single { it.trainNo == p.trainNo }.delayMin)

        // without internet for 20 minutes: old data is no longer called live
        val old = engine.gateStatus(guskara, user, boards(0, now - 20 * 60), now)
        assertEquals(GateState.MAYBE_CLOSED, old.state)
        assertTrue(old.passes.none { it.timeSource == TimeSource.LIVE })
    }

    @Test fun aLiveTrainCloseBehindATimetableTrainDoesNotConfirmItYet() {
        val (now, p) = lonely()
        // a special the timetable does not have: closes right after the timetable train's window
        val est = p.openEpochSec + 60 + GateEngine.TYPICAL_LEAD_MIN * 60
        val g = engine.gateStatus(guskara, user, mapOf("GKH" to LiveBoard(now, listOf(row("99999", "Test Special", est, est)))), now)
        assertTrue(g.window.any { it.trainNo == "99999" })
        assertEquals(GateState.MAYBE_CLOSED, g.state)
    }

    @Test fun delayIsKnownEvenWhenTheRowHasNoScheduledTime() {
        val (now, p) = lonely()
        val stop = db.route(p.trainNo).second.first { it.halt > 0 && it.code == "BHP" || it.code == "GKH" && it.halt > 0 }
        val due = p.passEpochSec + (sched(p.trainNo, stop.code) - p.passEpochSec).mod(86_400L).let { if (it > 43_200) it - 86_400 else it }
        val g = engine.gateStatus(guskara, user, mapOf(stop.code to LiveBoard(now, listOf(row(p.trainNo, p.trainName, null, due + 1800)))), now)
        assertEquals(30, g.passes.single { it.trainNo == p.trainNo }.delayMin)
    }

    @Test fun aGateWithoutAnyKnownTrainIsNotCalledOpen() {
        val ladakh = Gate("LC gate", LatLng(34.2, 77.6), null, "maps")
        val g = engine.gateStatus(ladakh, null, emptyMap(), at(10, 0))
        assertEquals(GateState.UNKNOWN, g.state)
        assertNull(g.distanceKm)
    }

    @Test fun trainsLeavingTheStationOnAnotherLineDoNotCloseTheGate() {
        // on the Katwa line 2 km north of Bandel; the main line to Barddhaman leaves Bandel to the north-west
        val next = db.trainsAt("BDC").mapNotNull { it.third?.stationCode }.toSet().mapNotNull { db.station(it) }
        val bandel = db.station("BDC")!!
        val katwa = next.single { it.name.contains("Bansberia", true) || it.code == "BSAE" }
        val f = 2.0 / com.phataklive.data.Geo.km(bandel.pos, katwa.pos)
        val gate = Gate("LC", LatLng(bandel.pos.lat + f * (katwa.pos.lat - bandel.pos.lat), bandel.pos.lng + f * (katwa.pos.lng - bandel.pos.lng)), null, "maps")
        val now = at(12, 0)
        val passing = (0..21 step 3).flatMap { engine.gateStatus(gate, null, emptyMap(), at(it, 0)).passes }.map { it.trainNo }.toSet()
        val other = db.trainsAt("BDC").map { it.first }.first { it.trainNo !in passing && it.trainNo[0] != '0' && db.route(it.trainNo).second.any { s -> s.code == "BWN" } }
        val live = mapOf("BDC" to LiveBoard(now, listOf(row(other.trainNo, other.trainName, now, now))))
        assertTrue(passing.isNotEmpty())
        assertTrue(engine.gateStatus(gate, null, live, now).passes.none { it.trainNo == other.trainNo })
    }

    @Test fun everyStatusIsConsistentAllDay() {
        for (m in 0 until 1440 step 7) {
            val now = at(m / 60, m % 60)
            val g = engine.gateStatus(guskara, user, emptyMap(), now)
            when (g.state) {
                GateState.CLOSED, GateState.MAYBE_CLOSED -> assertTrue(now in g.windowClose!!..g.windowOpen!!)
                GateState.CLOSING_SOON -> assertTrue(g.windowClose!! - now in 1..300)
                GateState.OPEN -> assertTrue(g.windowClose == null || g.windowClose > now)
                GateState.UNKNOWN -> error("trains are known here")
            }
            g.passes.forEach {
                val lead = (it.passEpochSec - it.closeEpochSec) / 60.0
                assertTrue("$lead", lead in 3.9..10.1)
            }
        }
    }

    @Test fun dayIsShownOnlyWhenItIsNotToday() {
        assertNull(GateEngine.otherDay(at(23, 59), at(0, 1)))
        assertEquals("24/12", GateEngine.otherDay(at(23, 59) + 120, at(0, 1)))
        assertEquals("12:05 AM", GateEngine.fmt(at(0, 5)))
        assertEquals("12:30 PM", GateEngine.fmt(at(12, 30)))
    }
}
