package com.phataklive.data

import android.content.Context
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * Offline India railway data shipped in assets/phatak.db: 10k stations with coordinates and every train's stops.
 * Many trains are listed only where they stop; the `via` table adds the stations they run past in between, so an
 * express is known at every station (and gate) on its way, not only where it halts.
 */
class PhatakDb(private val sql: Sql) {

    private fun station(r: Row, i: Int = 0) = Station(r.str(i), r.str(i + 1), LatLng(r.dbl(i + 2), r.dbl(i + 3)))

    /**
     * Stations within [radiusKm]. [passengerOnly] hides block cabins, loco sheds, yards etc.: they stay in the
     * timetable (useful for timing a gate between two points) but are not stations a user can go to.
     */
    fun nearbyStations(at: LatLng, radiusKm: Double, limit: Int = 30, passengerOnly: Boolean = true): List<Station> {
        val dLat = radiusKm / 110.574
        val dLng = radiusKm / (111.320 * cos(Math.toRadians(at.lat)).coerceAtLeast(0.1))
        return sql.query(
            "select code, name, lat, lng from station where lat between ? and ? and lng between ? and ?" +
                if (passengerOnly) PASSENGER_ONLY else "",
            "${at.lat - dLat}", "${at.lat + dLat}", "${at.lng - dLng}", "${at.lng + dLng}",
        ) { r ->
            val s = station(r)
            val d = Geo.km(at, s.pos)
            if (d <= radiusKm) s.copy(distanceKm = d) else null
        }.sortedBy { it.distanceKm }.take(limit)
    }

    /** Long hops (from, to) between consecutive stops with no known station in between, read once. */
    private val longHops: List<Pair<Station, Station>> by lazy {
        sql.query(
            "select a.code, a.name, a.lat, a.lng, b.code, b.name, b.lat, b.lng from hop h " +
                "join station a on a.code = h.a join station b on b.code = h.b",
        ) { r -> station(r) to station(r, 4) }
    }

    /** The [longHops] whose straight line runs past [gate] within [maxOffKm]. */
    fun hopsPast(gate: LatLng, maxOffKm: Double): List<Pair<Station, Station>> = longHops.filter { (a, b) ->
        val (t, off) = Geo.project(gate, a.pos, b.pos)
        t in -0.05..1.05 && off <= maxOffKm
    }

    fun station(code: String): Station? =
        sql.query("select code, name, lat, lng from station where code = ?", code) { r -> station(r) }.firstOrNull()

    /** A station run past between two stops, at [frac] (0..1) of the way. */
    private data class Pass(val station: Station, val frac: Double)

    private val passes = ConcurrentHashMap<Pair<String, String>, List<Pass>>()

    /** Stations a train runs past between its consecutive stops [a] and [b], in order. */
    private fun passesBetween(a: String, b: String): List<Pass> = passes.getOrPut(a to b) {
        sql.query(
            "select s.code, s.name, s.lat, s.lng, v.frac from via v join station s on s.code = v.station " +
                "where v.a = ? and v.b = ? order by v.seq", a, b,
        ) { r -> Pass(station(r), r.dbl(4)) }
    }

    /** A stop row starting at column [i]: seq, station, arr, dep, day, halt. A halt over midnight leaves the next day. */
    private fun stopAt(r: Row, i: Int, no: String, name: String, days: Int): StopTime {
        val day = r.int(i + 4)
        val arr = (day - 1) * 1440 + r.int(i + 2)
        var dep = (day - 1) * 1440 + r.int(i + 3)
        if (dep < arr) dep += 1440
        return StopTime(no, name, r.int(i), r.str(i + 1), arr, dep, r.int(i + 5), day, days)
    }

    /** [from] -> [to] at [p]: run past without stopping, timed by distance. */
    private fun passing(from: StopTime, to: StopTime, p: Pass): StopTime {
        val at = (from.depAbs + p.frac * (to.arrAbs - from.depAbs)).roundToInt()
        return from.copy(stationCode = p.station.code, arrAbs = at, depAbs = at, halt = 0, day = at / 1440 + 1)
    }

    /**
     * Every train that calls at or passes [stationCode], with its neighbouring stations on the line (stops or
     * stations it runs past) for interpolation.
     */
    fun trainsAt(stationCode: String): List<Triple<StopTime, StopTime?, StopTime?>> {
        val stops = sql.query(
            """
            select s.train_no, t.name, t.running_days,
                   s.seq, s.station, s.arr, s.dep, s.day, s.halt,
                   p.seq, p.station, p.arr, p.dep, p.day, p.halt,
                   n.seq, n.station, n.arr, n.dep, n.day, n.halt
            from stop s
            join train t on t.no = s.train_no
            left join stop p on p.train_no = s.train_no and p.seq = s.seq - 1
            left join stop n on n.train_no = s.train_no and n.seq = s.seq + 1
            where s.station = ?
            """.trimIndent(),
            stationCode,
        ) { r ->
            val no = r.str(0); val name = r.str(1); val days = r.int(2)
            val self = stopAt(r, 3, no, name, days)
            val prev = if (r.isNull(9)) null else stopAt(r, 9, no, name, days)
            val next = if (r.isNull(15)) null else stopAt(r, 15, no, name, days)
            Triple(self, prev, next)
        }.map { (self, prev, next) ->
            Triple(
                self,
                prev?.let { p -> passesBetween(p.stationCode, stationCode).lastOrNull()?.let { passing(p, self, it) } ?: p },
                next?.let { n -> passesBetween(stationCode, n.stationCode).firstOrNull()?.let { passing(self, n, it) } ?: n },
            )
        }
        val listed = stops.mapTo(HashSet()) { it.first.trainNo }
        val running = sql.query(
            """
            select s.train_no, t.name, t.running_days,
                   s.seq, s.station, s.arr, s.dep, s.day, s.halt,
                   n.seq, n.station, n.arr, n.dep, n.day, n.halt, v.seq
            from via v
            cross join stop s on s.station = v.a
            cross join stop n on n.train_no = s.train_no and n.seq = s.seq + 1 and n.station = v.b
            join train t on t.no = s.train_no
            where v.station = ?
            """.trimIndent(),
            stationCode,
        ) { r ->
            val no = r.str(0); val name = r.str(1); val days = r.int(2)
            if (no in listed) return@query null
            Triple(stopAt(r, 3, no, name, days), stopAt(r, 9, no, name, days), r.int(15))
        }.mapNotNull { (a, b, seq) ->
            val way = passesBetween(a.stationCode, b.stationCode)
            val self = way.getOrNull(seq - 1) ?: return@mapNotNull null
            Triple(passing(a, b, self),
                way.getOrNull(seq - 2)?.let { passing(a, b, it) } ?: a,
                way.getOrNull(seq)?.let { passing(a, b, it) } ?: b)
        }
        return stops + running
    }

    data class TrainMatch(val no: String, val name: String, val exact: Boolean, val alternatives: List<Pair<String, String>>)

    /**
     * Train by number ("13017", also Hindi/Bengali digits) or name ("ganadevta"). An exact number or name substring is
     * `exact`; otherwise the closest names by spelling are returned with `exact = false` so the UI can ask
     * "Did you mean…?" instead of silently picking a sibling train.
     */
    fun findTrain(number: String?, name: String?): TrainMatch? {
        number?.filter { it.isDigit() }?.map { Character.digit(it, 10) }?.joinToString("")?.takeIf { it.length == 5 }?.let { no ->
            trainName(no)?.let { return TrainMatch(no, it, true, emptyList()) }
        }
        val n = name?.trim()?.takeIf { it.length >= 3 } ?: return null
        val rows = sql.query("select no, name from train where name like ? order by length(name) limit 4", "%$n%") { r -> r.str(0) to r.str(1) }
        if (rows.isNotEmpty()) return TrainMatch(rows[0].first, rows[0].second, rows.size == 1, rows.drop(1))
        val ranked = fuzzyTrains(n)
        val best = ranked.firstOrNull() ?: return null
        return TrainMatch(best.first, best.second, false, ranked.drop(1))
    }

    /**
     * Passenger stations whose name matches [query]: names starting with it first, then containing it, then the
     * closest spellings ("guskra" -> Guskara, "bandle" -> Bandel), best first.
     */
    fun findStations(query: String, limit: Int = 3): List<Station> {
        val q = query.trim().lowercase()
        if (q.length < 3) return emptyList()
        val all = passengerStations
        // names starting with (then containing) what was typed, shortest first: the user may not have finished typing
        val typed = all.filter { it.code.equals(q, true) || it.name.lowercase().startsWith(q) }.sortedBy { it.name.length } +
            all.filter { !it.name.lowercase().startsWith(q) && it.name.lowercase().contains(q) }.sortedBy { it.name.length }
        val typedCodes = typed.map { it.code }.toSet()
        // closest spellings, for mistakes ("guskra" -> Guskara, "bandle" -> Bandel, "bali" -> Bally)
        val fuzzy = all.asSequence().filter { it.code !in typedCodes }
            .map { it to Fuzzy.nameScore(q, it.name) }.filter { it.second >= 0.6 }
            .sortedByDescending { it.second }.map { it.first }.take(limit).toList()
        // alternate the two lists, so a likely misspelling is not pushed out by longer names that merely start alike
        val out = ArrayList<Station>()
        val a = typed.iterator(); val b = fuzzy.iterator()
        while (out.size < limit && (a.hasNext() || b.hasNext())) {
            if (a.hasNext()) out += a.next()
            if (out.size < limit && b.hasNext()) out += b.next()
        }
        return out
    }

    /** All passenger stations, read once (~10k rows) for spelling-tolerant name search. */
    private val passengerStations: List<Station> by lazy {
        sql.query("select code, name, lat, lng from station where 1 = 1$PASSENGER_ONLY") { r -> station(r) }
    }

    /** Closest train names by character-trigram similarity; only clear matches (score >= 0.45), best first. */
    private fun fuzzyTrains(query: String, top: Int = 3): List<Pair<String, String>> {
        val q = Fuzzy.grams(query)
        if (q.isEmpty()) return emptyList()
        return sql.query("select no, name from train") { r ->
            val score = Fuzzy.similarity(q, Fuzzy.grams(r.str(1)))
            if (score >= 0.45) Triple(score, r.str(0), r.str(1)) else null
        }.sortedByDescending { it.first }.take(top).map { it.second to it.third }
    }

    data class RouteStop(val code: String, val name: String, val pos: LatLng, val arrAbs: Int, val depAbs: Int, val halt: Int)

    /** Days the train runs (bit0 = Monday) and its whole way: its stops and the stations it runs past (halt 0). */
    fun route(trainNo: String): Pair<Int, List<RouteStop>> {
        val days = sql.query("select running_days from train where no = ?", trainNo) { r -> r.int(0) }.firstOrNull() ?: 127
        val stops = sql.query(
            "select s.seq, s.station, s.arr, s.dep, s.day, s.halt, st.name, st.lat, st.lng from stop s " +
                "join station st on st.code = s.station where s.train_no = ? order by s.seq", trainNo,
        ) { r -> stopAt(r, 0, trainNo, "", days) to Station(r.str(1), r.str(6), LatLng(r.dbl(7), r.dbl(8))) }
        val out = ArrayList<RouteStop>()
        stops.forEachIndexed { i, (s, st) ->
            out += RouteStop(st.code, st.name, st.pos, s.arrAbs, s.depAbs, s.halt)
            val next = stops.getOrNull(i + 1)?.first ?: return@forEachIndexed
            for (p in passesBetween(s.stationCode, next.stationCode)) {
                val at = passing(s, next, p)
                out += RouteStop(p.station.code, p.station.name, p.station.pos, at.arrAbs, at.depAbs, 0)
            }
        }
        return days to out
    }

    fun trainName(no: String): String? = sql.query("select name from train where no = ?", no) { r -> r.str(0) }.firstOrNull()

    companion object {
        @Volatile private var instance: PhatakDb? = null
        private const val PASSENGER_ONLY = " and code not like 'XX-%' and name not like '%Cabin%' and name not like '%Loco Shed%'" +
            " and name not like '%Yard%' and name not like '%Goods%' and name not like '% Outer%'"

        /** Cheap: the database itself is unpacked and opened by the first query. */
        fun get(context: Context): PhatakDb = instance ?: synchronized(this) {
            instance ?: PhatakDb(AssetSql(context)).also { instance = it }
        }
    }
}
