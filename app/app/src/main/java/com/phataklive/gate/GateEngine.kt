package com.phataklive.gate

import com.phataklive.data.BoardRow
import com.phataklive.data.Gate
import com.phataklive.data.GatePass
import com.phataklive.data.GateState
import com.phataklive.data.GateStatus
import com.phataklive.data.Geo
import com.phataklive.data.LatLng
import com.phataklive.data.LiveDeparture
import com.phataklive.data.PhatakDb
import com.phataklive.data.Station
import com.phataklive.data.StopTime
import com.phataklive.data.TimeSource
import com.phataklive.data.TrainSighting
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Works out when each rail gate closes and opens, following how gatemen work (sources in README "Gate timing rule").
 *
 *   - The gate CLOSES when the station master sends the train towards it. Before taking off the departure signal
 *     (or giving line clear) for a train, the station master gives the gateman the train's number and direction;
 *     the gateman closes and locks the gate and reports back with his private number. So the gate goes down about
 *     [CLOSE_AHEAD_MIN] min before the train leaves the station behind the gate, and stays down while the train
 *     runs to it: the lead time is the run from that station to the gate, not a fixed number. A train that does
 *     not stop at that station runs through on signals cleared while it approaches: [THROUGH_EXTRA_MIN] more.
 *   - Gates within a station's limits work with that station's signals, which are not cleared more than 10 min
 *     before a train is due: on the arrival side the lead is capped at [STATION_GATE_MAX_LEAD_MIN].
 *   - The lead is kept within [MIN_LEAD_MIN]..[MAX_LEAD_MIN] (long sections, halts that are not block stations).
 *   - The gate OPENS [OPEN_AFTER_MIN] min after the train has passed: tail board / tail lamp check, then the station
 *     master's permission, given only when no other train is in the section. Windows of trains that follow each
 *     other closely are merged: the gate stays down.
 *
 * When the train reaches the gate: the offline data has every station the train passes, including ones where it
 * does not stop, so the gate is placed on the track segment between two neighbouring stations and the time is
 * interpolated by distance along that segment.
 * Live data (Google Maps station departures) shifts that time by the train's current delay.
 */
class GateEngine(private val db: PhatakDb) {

    companion object {
        /** private-number exchange + closing and locking the gate, before the train is sent off */
        const val CLOSE_AHEAD_MIN = 3
        /** a train that does not stop there runs through on signals cleared while it is still approaching */
        const val THROUGH_EXTRA_MIN = 3
        /** station signals are not taken off more than 10 min before the train is due (SR 3.36/2) */
        const val STATION_GATE_MAX_LEAD_MIN = 10
        const val MIN_LEAD_MIN = 4
        const val MAX_LEAD_MIN = 10
        /** lead used when the station the train comes from is unknown (live-only trains) */
        const val TYPICAL_LEAD_MIN = 8
        const val OPEN_AFTER_MIN = 3
        /** "Closing soon" in the last minutes before the gate goes down */
        const val SOON_MIN = 5
        const val LOOKAHEAD_MIN = 180
        /** a gap shorter than this is not worth opening for: the gate stays down between the two trains */
        private const val MERGE_GAP_SEC = 180
        private const val STATION_LIMIT_KM = 0.6
        private const val MAX_OFF_TRACK_KM = 1.2
        /** tried when no line passes within [MAX_OFF_TRACK_KM]: track that bends far away between two stations */
        private const val WIDE_OFF_TRACK_KM = 2.5
        /** a line this much farther from the gate than the nearest one is another railway, not the gate's */
        private const val OTHER_LINE_KM = 0.8
        /** live data older than this no longer counts as live */
        const val LIVE_MAX_AGE_SEC = 15 * 60L
        /** a gate this close to a station is on that station's line: a through section must pass the station too */
        private const val ANCHOR_KM = 3.0
        private const val ANCHOR_OFF_KM = 1.5
        /** in fog, live data shows trains many hours late: runs scheduled this long ago are still matched */
        private const val LATE_LOOKBACK_SEC = 20 * 3600L
        /** stations this close to a gate whose live boards can time a train for it */
        private const val LIVE_STATION_KM = 80.0
        /** a train position older than this says too little about where the train is now */
        private const val POS_MAX_AGE_SEC = 20 * 60
        /** stations are joined by straight lines; real track bends away from them by up to this much */
        private const val POS_MAX_OFF_KM = 3.0
        val IST: ZoneId = ZoneId.of("Asia/Kolkata")
        /** "7:23 PM" in IST, built by hand: Android's formatter may put a narrow no-break space before PM. */
        fun fmt(epochSec: Long): String {
            val t = java.time.Instant.ofEpochSecond(epochSec).atZone(IST)
            val h = t.hour % 12
            return "${if (h == 0) 12 else h}:${"%02d".format(java.util.Locale.ROOT, t.minute)} ${if (t.hour < 12) "AM" else "PM"}"
        }
        /** "26/12" in IST when [epochSec] is not today, else null: a weekly train's next run can be days away. */
        fun otherDay(epochSec: Long, nowSec: Long): String? {
            val d = Instant.ofEpochSecond(epochSec).atZone(IST).toLocalDate()
            return if (d == Instant.ofEpochSecond(nowSec).atZone(IST).toLocalDate()) null else "${d.dayOfMonth}/${d.monthValue}"
        }
    }

    /** Live departures fetched per station code, with the time they were fetched. */
    data class LiveBoard(val fetchedEpochSec: Long, val rows: List<LiveDeparture>)

    // ---------------------------------------------------------------- timetable -> real time

    /** Epoch seconds for minute [absMin] of a run that started on [start] (IST). */
    private fun epoch(start: LocalDate, absMin: Double): Long =
        start.atStartOfDay(IST).toEpochSecond() + (absMin * 60).roundToInt()

    private fun runsOn(runningDays: Int, start: LocalDate): Boolean {
        val bit = start.dayOfWeek.value - 1         // bit0 = Monday ... bit6 = Sunday
        return (runningDays shr bit) and 1 == 1
    }

    /** Run start dates whose call at minute [absMin] lands in [from, to]. */
    private fun runsInWindow(st: StopTime, absMin: Double, from: Long, to: Long): List<LocalDate> {
        val back = (absMin / 1440).toLong() + 1
        var d = Instant.ofEpochSecond(from).atZone(IST).toLocalDate().minusDays(back)
        val last = Instant.ofEpochSecond(to).atZone(IST).toLocalDate()
        val out = ArrayList<LocalDate>(2)
        while (d <= last) {
            if (runsOn(st.runningDays, d) && epoch(d, absMin) in from..to) out += d
            d = d.plusDays(1)
        }
        return out
    }

    /** Boards fetched recently enough to be called live: after a lost connection old ones must not pass as live. */
    private fun fresh(live: Map<String, LiveBoard>, nowSec: Long) = live.filterValues { nowSec - it.fetchedEpochSec <= LIVE_MAX_AGE_SEC }

    private fun matchLive(board: LiveBoard?, trainNo: String, trainName: String, schedEpoch: Long): LiveDeparture? {
        if (board == null) return null
        return board.rows.filter { it.realtime }.filter { row ->
            row.trainNo == trainNo || (row.trainNo == null && row.trainName.equals(trainName, ignoreCase = true))
        }.minByOrNull { abs((it.schedEpochSec ?: it.estEpochSec) - schedEpoch) }
            ?.takeIf { abs((it.schedEpochSec ?: it.estEpochSec) - schedEpoch) < 6 * 3600 }
    }

    // ---------------------------------------------------------------- live GPS position -> time

    // the timetable never changes while the app runs, so what is read from it is kept (up to a size)
    private val routes = ConcurrentHashMap<String, List<PhatakDb.RouteStop>>()
    private val calls = ConcurrentHashMap<String, List<Triple<StopTime, StopTime?, StopTime?>>>()
    private val pastCache = ConcurrentHashMap<LatLng, Map<String, Placement>>()

    private fun <K : Any, V : Any> ConcurrentHashMap<K, V>.keep(key: K, max: Int, make: () -> V): V {
        get(key)?.let { return it }
        val v = make()
        if (size >= max) clear()
        put(key, v)
        return v
    }

    private fun routeOf(no: String) = routes.keep(no, 2500) { db.route(no).second }
    private fun trainsAt(code: String) = calls.keep(code, 120) { db.trainsAt(code) }

    /**
     * When the train reaches timetable minute [targetAbs] of its run, worked out from the GPS position Google
     * reports for it: find where the train is on its route, then add the timetable's running time from there.
     * Google's own estimate carries the delay last reported at a station and can lag several minutes behind a
     * train that is making up time; the position does not. Returns null when there is no usable position.
     */
    private fun positionEta(no: String, start: LocalDate, targetAbs: Double, lv: LiveDeparture, nowSec: Long): Long? {
        val pos = lv.trainPos ?: return null
        val ts = lv.trainPosEpochSec ?: return null
        if (nowSec - ts > POS_MAX_AGE_SEC || ts > nowSec + 120) return null
        val route = routeOf(no)
        if (route.size < 2) return null
        // standing at a station: it leaves at its departure time or later, never before
        val at = route.withIndex().filter { Geo.km(pos, it.value.pos) < STATION_LIMIT_KM }
            .minByOrNull { abs(epoch(start, it.value.depAbs.toDouble()) - ts) }?.value
        var eta: Long
        if (at != null) {
            val leaves = maxOf(ts, epoch(start, at.depAbs.toDouble()))
            eta = leaves + ((targetAbs - at.depAbs) * 60).roundToLong()
            if (targetAbs < at.arrAbs) return eta.coerceAtMost(ts)          // the gate is behind it: already passed
        } else {
            var best: Pair<Double, Double>? = null   // (offTrack, posAbs)
            for (i in 0 until route.size - 1) {
                val a = route[i]; val b = route[i + 1]
                val (t, off) = Geo.project(pos, a.pos, b.pos)
                if (t < -0.05 || t > 1.05 || off > POS_MAX_OFF_KM) continue
                val posAbs = a.depAbs + t.coerceIn(0.0, 1.0) * (b.arrAbs - a.depAbs)
                // of two candidate sections, prefer the one that fits this run's timing
                if (best == null || off < best.first) best = off to posAbs
            }
            val posAbs = best?.second ?: return null
            eta = ts + ((targetAbs - posAbs) * 60).roundToLong()
            if (targetAbs < posAbs) return eta                                // already passed
        }
        // not there yet: it can't arrive before now
        return maxOf(eta, nowSec)
    }

    /** A run's row on a live board, and how late Google says it is there. */
    private data class LiveMatch(val row: LiveDeparture, val board: LiveBoard, val delaySec: Long)

    /** Google's delay for [row]: against its own scheduled time, or the timetable's when it gives none. */
    private fun googleDelay(row: LiveDeparture, schedEpoch: Long) = row.estEpochSec - (row.schedEpochSec ?: schedEpoch)

    /**
     * This run's row on any fetched live board of a station on the train's route. Google's card for a station lists
     * only trains that stop there, so an express that runs through the gate's own station is found at the stations
     * where it stops (Barddhaman, Bolpur for Guskara). A fresh GPS position wins; otherwise the nearest station.
     */
    private fun findLive(no: String, name: String, start: LocalDate, gate: LatLng, live: Map<String, LiveBoard>): LiveMatch? {
        if (live.isEmpty()) return null
        var best: LiveMatch? = null
        var bestScore = Double.MAX_VALUE
        for (rs in routeOf(no)) {
            val board = live[rs.code] ?: continue
            val sched = epoch(start, rs.depAbs.toDouble())
            val lv = matchLive(board, no, name, sched) ?: continue
            val fresh = lv.trainPos != null && lv.trainPosEpochSec != null && board.fetchedEpochSec - lv.trainPosEpochSec < POS_MAX_AGE_SEC
            val score = Geo.km(gate, rs.pos) - if (fresh) 10_000 else 0
            if (score < bestScore) { best = LiveMatch(lv, board, googleDelay(lv, sched)); bestScore = score }
        }
        return best
    }

    /** Kilometres along [route] (stations joined by straight lines) to the point nearest [p], or null when [p] is off the line. */
    private fun alongKm(route: List<PhatakDb.RouteStop>, p: LatLng, maxOffKm: Double): Double? {
        var done = 0.0
        var best: Pair<Double, Double>? = null     // (offTrack, km)
        for (i in 0 until route.size - 1) {
            val a = route[i].pos; val b = route[i + 1].pos
            val len = Geo.km(a, b)
            val (t, off) = Geo.project(p, a, b)
            if (t in -0.05..1.05 && off <= maxOffKm && (best == null || off < best.first)) best = off to done + t.coerceIn(0.0, 1.0) * len
            done += len
        }
        return best?.second
    }

    /**
     * Where the train was last seen on its way to [gate], from the GPS position on its live row: the nearest station
     * and the distance left along its line. Null when there is no fresh position or the train is already past the gate.
     */
    private fun sighting(no: String, gate: LatLng, lv: LiveDeparture?, nowSec: Long): TrainSighting? {
        val pos = lv?.trainPos ?: return null
        val ts = lv.trainPosEpochSec ?: return null
        if (nowSec - ts > POS_MAX_AGE_SEC || ts > nowSec + 120) return null
        val route = routeOf(no)
        if (route.size < 2) return null
        val trainKm = alongKm(route, pos, POS_MAX_OFF_KM) ?: return null
        val gateKm = alongKm(route, gate, POS_MAX_OFF_KM) ?: return null
        val left = gateKm - trainKm
        if (left < -0.3) return null
        val st = db.nearbyStations(pos, 8.0, limit = 1).firstOrNull() ?: return null
        return TrainSighting(st.name, st.distanceKm < 0.8, left.coerceAtLeast(0.0), ts)
    }

    /** Delay in seconds for this run: from the train's GPS position when usable, else [google]'s estimate. */
    private fun liveDelay(no: String, start: LocalDate, targetAbs: Double, lv: LiveDeparture, google: Long, nowSec: Long): Long {
        val sched = epoch(start, targetAbs)
        val byPos = positionEta(no, start, targetAbs, lv, nowSec)?.minus(sched)
        // a position that disagrees wildly with Google belongs to another run: ignore it
        return if (byPos != null && abs(byPos - google) < 45 * 60) byPos else google
    }

    // ---------------------------------------------------------------- gate placement

    private val stationCache = ConcurrentHashMap<String, Station>()
    private fun stationOf(code: String): Station? = stationCache[code] ?: db.station(code)?.also { stationCache[code] = it }

    /** [leadMin]: how long before the train reaches the gate it goes down */
    private data class Placement(val station: Station, val stop: StopTime, val gateAbsMin: Double, val offTrackKm: Double, val leadMin: Double)

    private fun place(gate: LatLng, s: Station, self: StopTime, prev: StopTime?, next: StopTime?, maxOffKm: Double): Placement? {
        // gate at this station: best possible fit, so the train is timed (and live-matched) here
        val atStation = Geo.km(gate, s.pos) < STATION_LIMIT_KM
        var best: Placement? = null
        var bestAlong = Double.NEGATIVE_INFINITY
        fun consider(other: StopTime?, forward: Boolean) {
            other ?: return
            val o = stationOf(other.stationCode) ?: return
            val (t, off) = Geo.project(gate, s.pos, o.pos)
            if (!atStation && (t < -0.05 || t > 1.05 || off > maxOffKm)) return
            val tc = t.coerceIn(0.0, 1.0)
            val abs: Double
            var lead: Double
            if (forward) {
                // the train leaves this station, passes the gate, then reaches [other]
                var run = (other.arrAbs - self.depAbs).toDouble(); if (run < 0) run += 1440
                abs = self.depAbs + tc * run
                lead = tc * run + CLOSE_AHEAD_MIN + if (self.halt == 0 && prev != null) THROUGH_EXTRA_MIN else 0
                if (Geo.km(gate, o.pos) < STATION_LIMIT_KM) lead = min(lead, STATION_GATE_MAX_LEAD_MIN.toDouble())
                if (atStation && prev != null) {
                    // a gate inside this station's limits goes down for the train's ARRIVAL (reception signals),
                    // even on the leaving side, and stays down through the halt until the train has passed it
                    var inRun = (self.arrAbs - prev.depAbs).toDouble(); if (inRun < 0) inRun += 1440
                    val arrLead = min(inRun + CLOSE_AHEAD_MIN + if (prev.halt == 0) THROUGH_EXTRA_MIN else 0,
                        STATION_GATE_MAX_LEAD_MIN.toDouble())
                    lead = maxOf(lead, abs - self.arrAbs + arrLead)
                }
            } else {
                // the train leaves [other], passes the gate, then reaches this station
                var run = (self.arrAbs - other.depAbs).toDouble(); if (run < 0) run += 1440
                abs = self.arrAbs - tc * run
                lead = (1 - tc) * run + CLOSE_AHEAD_MIN + if (other.halt == 0) THROUGH_EXTRA_MIN else 0
                if (atStation) lead = min(lead, STATION_GATE_MAX_LEAD_MIN.toDouble())
            }
            val p = Placement(s, self, abs, if (atStation) 0.0 else off, lead.coerceIn(MIN_LEAD_MIN.toDouble(), MAX_LEAD_MIN.toDouble()))
            // at a station, the side the gate lies on decides whether the train passes it arriving or leaving
            if (atStation) { if (t > bestAlong) { best = p; bestAlong = t } }
            else if (best == null || off < best!!.offTrackKm) best = p
        }
        consider(next, true)
        consider(prev, false)
        if (best == null && atStation) best = Placement(s, self, (self.arrAbs + self.depAbs) / 2.0, 0.0, TYPICAL_LEAD_MIN.toDouble())
        return best
    }

    // ---------------------------------------------------------------- public API

    /** Every timetable train that passes [gate], timed once each from the station it fits best (the timetable never changes). */
    private fun trainsPast(gate: LatLng): Map<String, Placement> = pastCache.keep(gate, 400) {
        trainsWithin(gate, MAX_OFF_TRACK_KM).ifEmpty { trainsWithin(gate, WIDE_OFF_TRACK_KM) }
    }

    private fun trainsWithin(gate: LatLng, maxOffKm: Double): Map<String, Placement> {
        val stations = db.nearbyStations(gate, 10.0, limit = 6, passengerOnly = false)
        val nearest = db.nearbyStations(gate, 10.0, limit = 1).firstOrNull()
        val bestByTrain = HashMap<String, Placement>()
        for (s in stations) {
            for ((self, prev, next) in trainsAt(s.code)) {
                val p = place(gate, s, self, prev, next, maxOffKm) ?: continue
                val cur = bestByTrain[self.trainNo]
                if (cur == null || p.offTrackKm < cur.offTrackKm) bestByTrain[self.trainNo] = p
            }
        }
        // where two railways run near each other, only the one the gate stands on closes it
        bestByTrain.values.minOfOrNull { it.offTrackKm }?.let { own -> bestByTrain.values.removeAll { it.offTrackKm > own + OTHER_LINE_KM } }

        // long hops with no known station in between: any whose straight line runs past the gate counts. When the
        // gate is next to a station, that station must lie on the same line too, so a chord of some other railway
        // that happens to cross near the gate is ignored.
        val nearCodes = stations.map { it.code }.toHashSet()
        val anchor = nearest?.takeIf { Geo.km(gate, it.pos) < ANCHOR_KM }
        for ((a, b) in db.hopsPast(gate, maxOffKm)) {
            if (a.code in nearCodes || b.code in nearCodes) continue          // already timed above
            if (anchor != null) {
                val (t, off) = Geo.project(anchor.pos, a.pos, b.pos)
                if (t !in -0.05..1.05 || off > ANCHOR_OFF_KM) continue
            }
            for ((self, _, next) in trainsAt(a.code)) {
                if (next?.stationCode != b.code || self.trainNo in bestByTrain) continue
                place(gate, a, self, null, next, maxOffKm)?.let { bestByTrain[self.trainNo] = it }
            }
        }
        return bestByTrain
    }

    /**
     * Stations whose live boards are still needed to time the trains past [gates], given the boards in [have]:
     * for each train, the stations within [LIVE_STATION_KM] where it stops. Picks the stations that cover the
     * most trains, at most [max].
     */
    fun liveStationsFor(gates: List<LatLng>, have: Set<String>, max: Int): List<Station> {
        val dist = HashMap<String, Double>()
        var open = ArrayList<Set<String>>()
        // a train that passes several gates is asked for once, at the first gate it passes
        for ((no, g) in gates.flatMap { g -> trainsPast(g).keys.map { it to g } }.distinctBy { it.first }) {
            val halts = routeOf(no).filter { it.halt > 0 && Geo.km(g, it.pos) <= LIVE_STATION_KM }
            if (halts.isEmpty() || halts.any { it.code in have }) continue
            halts.forEach { dist[it.code] = min(dist[it.code] ?: Double.MAX_VALUE, Geo.km(g, it.pos)) }
            open += halts.map { it.code }.toSet()
        }
        val picked = ArrayList<String>()
        while (picked.size < max && open.isNotEmpty()) {
            val counts = open.flatten().groupingBy { it }.eachCount()
            val pick = counts.keys.maxWith(compareBy<String>({ counts[it]!! }, { -(dist[it] ?: 0.0) }))
            picked += pick
            open = ArrayList(open.filter { pick !in it })
        }
        return picked.mapNotNull { db.station(it) }
    }

    /** Status of [gate] at [nowSec]; [user] is null while the phone's location is not known. */
    fun gateStatus(gate: Gate, user: LatLng?, boards: Map<String, LiveBoard>, nowSec: Long): GateStatus {
        val live = fresh(boards, nowSec)
        val nearest = db.nearbyStations(gate.pos, 10.0, limit = 1).firstOrNull()
        val from = nowSec - (OPEN_AFTER_MIN + MAX_LEAD_MIN) * 60L
        val to = nowSec + LOOKAHEAD_MIN * 60L
        val bestByTrain = trainsPast(gate.pos)

        val passes = ArrayList<GatePass>()
        for ((no, p) in bestByTrain) {
            for (start in runsInWindow(p.stop, p.gateAbsMin, from - LATE_LOOKBACK_SEC, to)) {
                val sched = epoch(start, p.gateAbsMin)
                val found = findLive(no, p.stop.trainName, start, gate.pos, live)
                val lv = found?.row
                // special trains (0xxxx) run only in some seasons (summer specials in December): only when Google lists them
                if (lv == null && no.startsWith("0")) continue
                val delaySec = if (found == null) 0L else liveDelay(no, start, p.gateAbsMin, found.row, found.delaySec, nowSec)
                val pass = sched + delaySec
                val close = pass - (p.leadMin * 60).roundToLong()
                val open = pass + OPEN_AFTER_MIN * 60
                if (open < from || close > to) continue
                passes += GatePass(
                    trainNo = no, trainName = p.stop.trainName, passEpochSec = pass,
                    closeEpochSec = close, openEpochSec = open,
                    delayMin = (delaySec / 60).toInt(),
                    timeSource = if (lv != null) TimeSource.LIVE else TimeSource.SCHEDULED,
                    liveCheckedEpochSec = found?.board?.fetchedEpochSec,
                    viaStation = p.station.name,
                    sighting = sighting(no, gate.pos, lv, nowSec),
                )
            }
        }

        // live trains Google lists that the offline timetable does not have (specials, new trains). A train the
        // timetable knows but does not bring past this gate leaves the station on another line: it is not added.
        if (nearest != null && Geo.km(gate.pos, nearest.pos) < 3.0) {
            val board = live[nearest.code]
            val travelSec = (Geo.km(gate.pos, nearest.pos) / 40.0 * 3600).toLong()   // ~40 km/h near a station
            val known = trainsAt(nearest.code)
            val knownNames = known.mapTo(HashSet()) { it.first.trainName.lowercase() }
            bestByTrain.values.mapTo(knownNames) { it.stop.trainName.lowercase() }
            fun isKnown(lv: LiveDeparture): Boolean = bestByTrain.isNotEmpty() &&
                (lv.trainNo?.let { it in bestByTrain || routeOf(it).isNotEmpty() } ?: (lv.trainName.lowercase() in knownNames))
            board?.rows?.filter { it.realtime && !isKnown(it) }?.forEach { lv ->
                val close = lv.estEpochSec - travelSec - TYPICAL_LEAD_MIN * 60
                val open = lv.estEpochSec + travelSec + OPEN_AFTER_MIN * 60
                if (open < from || close > to) return@forEach
                passes += GatePass(lv.trainNo ?: "—", lv.trainName, lv.estEpochSec, close, open, lv.delayMin,
                    TimeSource.LIVE, board.fetchedEpochSec, nearest.name)
            }
        }

        passes.sortBy { it.closeEpochSec }
        val distKm = user?.let { Geo.km(it, gate.pos) }
        // no train of the timetable could be placed here: saying "open" would be a guess
        if (bestByTrain.isEmpty() && passes.isEmpty()) return GateStatus(gate, distKm, nearest, GateState.UNKNOWN,
            "No train times known for this gate", "", false, emptyList())
        return summarize(gate, distKm, nearest, passes, nowSec)
    }

    private class Window(var close: Long, var open: Long, val trains: MutableList<GatePass>)

    /** Merges overlapping / back-to-back windows ([passes] sorted by closing time): the gate does not go up between them. */
    private fun windowsOf(passes: List<GatePass>): List<Window> {
        val windows = ArrayList<Window>()
        for (p in passes) {
            val last = windows.lastOrNull()
            if (last != null && p.closeEpochSec <= last.open + MERGE_GAP_SEC) {
                last.open = maxOf(last.open, p.openEpochSec); last.trains += p
            } else windows += Window(p.closeEpochSec, p.openEpochSec, mutableListOf(p))
        }
        return windows
    }

    private fun summarize(gate: Gate, distKm: Double?, nearest: Station?, passes: List<GatePass>, now: Long): GateStatus {
        val windows = windowsOf(passes).filter { it.open >= now }

        fun describe(w: Window): String = w.trains.joinToString("\n") { t ->
            val src = if (t.timeSource == TimeSource.LIVE) {
                val late = when {
                    t.delayMin > 0 -> "${t.delayMin} min late"
                    t.delayMin < 0 -> "${-t.delayMin} min early"
                    else -> "on time"
                }
                "live: $late"
            } else "scheduled – not live-verified"
            "${t.trainNo} ${t.trainName} · passes ~${fmt(t.passEpochSec)} ($src)"
        }
        fun allLive(w: Window) = w.trains.all { it.timeSource == TimeSource.LIVE }

        val current = windows.firstOrNull { now in it.close..it.open }
        val upcoming = windows.firstOrNull { it.close > now }
        // a live train itself must keep the gate down now; one that only follows a timetable train closely does not count yet
        val confirmed = windowsOf(passes.filter { it.timeSource == TimeSource.LIVE }).any { now in it.close..it.open }
        val (state, headline, detail, verified) = when {
            // no train passing now is confirmed by live data: the timetable says one is due, but it may be late
            current != null && !confirmed -> Quad(GateState.MAYBE_CLOSED,
                "Gate may be closed · opens ~${fmt(current.open)}", describe(current), false)
            // confirmed by a live train passing now (others in the same closing time may be from the timetable)
            current != null -> Quad(GateState.CLOSED,
                "Gate CLOSED · opens ~${fmt(current.open)}", describe(current), true)
            upcoming != null && upcoming.close - now <= SOON_MIN * 60 -> Quad(GateState.CLOSING_SOON,
                "Closing at ~${fmt(upcoming.close)} (in ${((upcoming.close - now) / 60).coerceAtLeast(0)} min)",
                describe(upcoming), allLive(upcoming))
            upcoming != null -> Quad(GateState.OPEN,
                "Gate OPEN now · will close at ~${fmt(upcoming.close)}, reopen ~${fmt(upcoming.open)}",
                describe(upcoming), allLive(upcoming))
            else -> Quad(GateState.OPEN, "Gate OPEN · no train in the next ${LOOKAHEAD_MIN / 60} h",
                "No train in the timetable or live data passes this gate soon.", false)
        }
        val w = current ?: upcoming
        return GateStatus(gate, distKm, nearest, state, headline, detail, verified, passes,
            window = w?.trains ?: emptyList(), windowClose = w?.close, windowOpen = w?.open)
    }

    private data class Quad(val a: GateState, val b: String, val c: String, val d: Boolean)

    /** Next trains at a station: timetable rows, shifted and confirmed by live data where available. */
    fun board(station: Station, fetched: LiveBoard?, liveError: String?, nowSec: Long): com.phataklive.data.StationBoard {
        val live = fetched?.takeIf { nowSec - it.fetchedEpochSec <= LIVE_MAX_AGE_SEC }
        val to = nowSec + LOOKAHEAD_MIN * 60L
        val rows = ArrayList<BoardRow>()
        val seen = HashSet<String>()
        for ((self, _, _) in trainsAt(station.code)) {
            val absMin = self.depAbs.toDouble()
            for (start in runsInWindow(self, absMin, nowSec - if (live == null) 120 else LATE_LOOKBACK_SEC, to)) {
                val sched = epoch(start, absMin)
                val lv = matchLive(live, self.trainNo, self.trainName, sched)
                // same rule as at the gate: seasonal specials only count when Google lists them
                if (lv == null && self.trainNo.startsWith("0")) continue
                val delay = if (lv == null) 0L else liveDelay(self.trainNo, start, absMin, lv, googleDelay(lv, sched), nowSec)
                val t = sched + delay
                if (t < nowSec - 120 || t > to) continue
                if (self.halt == 0 && lv == null && t > nowSec + 90 * 60) continue   // far-off pass-throughs: less noise
                rows += BoardRow(self.trainNo, self.trainName, t, (delay / 60).toInt(),
                    if (lv != null) TimeSource.LIVE else TimeSource.SCHEDULED, lv?.platform, self.halt > 0)
                seen += self.trainNo
            }
        }
        live?.rows?.filter { it.realtime && (it.trainNo == null || it.trainNo !in seen) }?.forEach { lv ->
            if (lv.estEpochSec in (nowSec - 120)..to)
                rows += BoardRow(lv.trainNo ?: "—", lv.trainName, lv.estEpochSec, lv.delayMin, TimeSource.LIVE, lv.platform, true)
        }
        rows.sortBy { it.timeEpochSec }
        return com.phataklive.data.StationBoard(station, rows, live?.rows?.any { it.realtime } == true, liveError)
    }
}
