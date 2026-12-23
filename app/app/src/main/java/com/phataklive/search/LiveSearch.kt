package com.phataklive.search

import com.phataklive.data.Clock
import com.phataklive.data.Fuzzy
import com.phataklive.data.Gate
import com.phataklive.data.Geo
import com.phataklive.data.LatLng
import com.phataklive.data.PhatakDb
import com.phataklive.data.Station
import com.phataklive.gate.GateEngine
import com.phataklive.net.GoogleMaps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import kotlin.math.abs

/**
 * Online part of Phatak Live: which Google Maps lookups to run, running them in parallel,
 * and the live status of a single train.
 */
class LiveSearch(private val db: PhatakDb) {

    sealed class Call {
        /** gates Google knows within [radiusKm] of [center] (the user when null) */
        data class GateSearch(val radiusKm: Double, val center: LatLng? = null) : Call()
        /** a Maps search biased to [center] (the user when null); [radiusKm] null = anywhere in India */
        data class MapsSearch(val query: String, val center: LatLng? = null, val radiusKm: Double? = 30.0) : Call()
        data class StationLive(val station: Station) : Call()
    }

    /**
     * Automatic scan: live trains at the four nearest stations and, with [findGates], the gates around the user and
     * near the two nearest stations. Gates don't move, so they are not looked up again on every refresh.
     */
    fun nearbyPlan(radiusKm: Int, stations: List<Station>, findGates: Boolean): List<Call> =
        (if (!findGates) emptyList() else listOf<Call>(Call.GateSearch(radiusKm.toDouble())) +
            stations.take(2).map { Call.MapsSearch("railway gate near ${it.name}", radiusKm = maxOf(radiusKm, 30).toDouble()) }) +
            stations.take(4).map { Call.StationLive(it) }

    private fun english(q: String) = q.any { it in 'a'..'z' || it in 'A'..'Z' }

    /**
     * Typed gate search, anywhere in India. The user's own words go to Google Maps as typed (Maps understands Hindi
     * and Bengali script and corrects spelling), plus a "railway gate" variant; stations whose name matches the
     * place part of the query, even misspelled, add the gates around them.
     */
    fun gatePlan(query: String, stations: List<Station>): List<Call> {
        val q = query.trim()
        return (listOf(Call.MapsSearch(q, radiusKm = null)) +
            if (english(q)) mapsVariants(q).map { Call.MapsSearch(it, radiusKm = null) }
            else listOf(Call.MapsSearch("$q রেল গেট phatak", radiusKm = null))) +
            stations.take(2).map { Call.MapsSearch("railway gate near ${it.name}", it.pos, 8.0) } +
            listOfNotNull(stations.firstOrNull()?.let { Call.GateSearch(6.0, it.pos) })
    }

    /** Google names gates either way, so both are asked: "<place> railway gate" and "<place> level crossing". */
    private fun mapsVariants(q: String): List<String> {
        val place = Fuzzy.placePart(q).ifBlank { q }
        return listOf("$place railway gate", "$place level crossing").distinct()
    }

    /**
     * Drops gates Google adds for weak queries (any gate near the map centre): a gate is kept when its name looks
     * like the typed place or it lies near a station that matches. Without a matching station everything is kept.
     */
    fun relevant(gates: List<Gate>, query: String, stations: List<Station>): List<Gate> {
        if (stations.isEmpty()) return gates
        val place = Fuzzy.placePart(query).ifBlank { query }
        return gates.filter { g ->
            Fuzzy.nameScore(place, g.name) >= 0.6 || g.name.contains(place, ignoreCase = true) ||
                stations.any { Geo.km(it.pos, g.pos) <= 15.0 }
        }
    }

    /** Gates near one station (a picked "Gates near … station" suggestion). */
    fun stationGatePlan(st: Station): List<Call> =
        listOf(Call.GateSearch(6.0, st.pos), Call.MapsSearch("railway gate near ${st.name}", st.pos, 8.0))

    /** Best name match to [query] first (in steps, so close spellings tie), then nearest to [from]. */
    fun rank(gates: List<Gate>, query: String, from: LatLng): List<Gate> {
        val q = Fuzzy.grams(query)
        return gates.sortedWith(
            compareByDescending<Gate> { (Fuzzy.similarity(q, Fuzzy.grams(it.name)) * 5).toInt() }.thenBy { Geo.km(from, it.pos) },
        )
    }

    sealed class Suggestion {
        data class GatePlace(val gate: Gate, val address: String?, val distanceKm: Double) : Suggestion()
        data class NearStation(val station: Station, val distanceKm: Double) : Suggestion()
    }

    /**
     * Suggestions while the user types: gates Google Maps finds for the words so far (anywhere, spelling corrected)
     * and stations whose name is close to the place part, as "Gates near … station".
     */
    suspend fun suggest(query: String, user: LatLng): List<Suggestion> = coroutineScope {
        val q = query.trim()
        val stationsJob = async(Dispatchers.IO) { runCatching { db.findStations(Fuzzy.placePart(q).ifBlank { q }, 2) }.getOrDefault(emptyList()) }
        // the words as typed go too: Google corrects spelling best on the full text ("bali raliway crosing")
        val queries = (listOf(q) + if (english(q)) mapsVariants(q) else emptyList()).distinct()
        val placeJobs = queries.map { mq -> async { runCatching { runInterruptible(Dispatchers.IO) { GoogleMaps.searchPlaces(mq, user, null) } }.getOrDefault(emptyList()) } }
        val gates = placeJobs.flatMap { it.await() }.filter { GoogleMaps.isGateName(it.name) }
            .distinctBy { "${it.name.lowercase()}|${(it.pos.lat * 500).toInt()}|${(it.pos.lng * 500).toInt()}" }
            .map { Gate(it.name, it.pos, it.placeId, "maps") to it.address }
        val stations = stationsJob.await()
        val ranked = rank(relevant(gates.map { it.first }, q, stations), q, user).take(4)
        ranked.map { g -> Suggestion.GatePlace(g, gates.first { it.first === g }.second, Geo.km(user, g.pos)) } +
            stations.map { Suggestion.NearStation(it, Geo.km(user, it.pos)) }
    }

    /** [gatesFailed]: no gate search got an answer, so an empty [gates] does not mean there are none. */
    data class SearchResult(val gates: List<Gate>, val live: Map<String, GateEngine.LiveBoard>, val errors: Map<String, String>, val gatesFailed: Boolean)

    suspend fun run(calls: List<Call>, user: LatLng, radiusKm: Double): SearchResult = coroutineScope {
        val gates = ArrayList<Gate>()
        val live = HashMap<String, GateEngine.LiveBoard>()
        val errors = HashMap<String, String>()
        val jobs = calls.map { c ->
            async {
                // interruptible: a newer scan cancels this one's requests instead of leaving them to run on
                c to runCatching { runInterruptible(Dispatchers.IO) {
                    when (c) {
                        is Call.GateSearch -> GoogleMaps.searchGates(c.center ?: user, c.radiusKm)
                        is Call.MapsSearch -> GoogleMaps.searchPlaces(c.query, c.center ?: user, c.radiusKm)
                            .filter { p -> GoogleMaps.isGateName(p.name) }
                            .map { Gate(it.name, it.pos, it.placeId, "maps") }
                        is Call.StationLive -> GoogleMaps.stationDepartures(c.station.name, c.station.code, c.station.pos)
                            .let { GateEngine.LiveBoard(Clock.now(), it) }
                    }
                } }
            }
        }
        for ((c, r) in jobs.awaitAll()) {
            val v = r.getOrNull()
            when {
                r.isFailure && c is Call.StationLive -> errors[c.station.code] = r.exceptionOrNull()?.message ?: "network error"
                v is List<*> -> v.filterIsInstance<Gate>().forEach { g ->
                    if (gates.none { it.sameAs(g) }) gates += g
                }
                v is GateEngine.LiveBoard && c is Call.StationLive -> live[c.station.code] = v
            }
        }
        val searches = jobs.map { it.await() }.filter { it.first !is Call.StationLive }
        SearchResult(gates, live, errors, searches.isNotEmpty() && searches.all { it.second.isFailure })
    }

    // ------------------------------------------------------------------ live train status

    data class NextStop(val station: String, val code: String, val sched: Long, val est: Long, val platform: String?)

    data class TrainStatus(
        val no: String, val name: String, val live: Boolean, val delayMin: Int, val lastSeen: String?,
        val next: List<NextStop>,
        /** false when the typed name only matched approximately; [alternatives] are other close trains */
        val exactMatch: Boolean = true, val alternatives: List<Pair<String, String>> = emptyList(),
    )

    /** Hindi (०-९) and Bengali (০-৯) digits count as digits too. */
    private fun fiveDigits(s: String): String? =
        Regex("\\d{5}").find(s.map { if (it.isDigit()) '0' + Character.digit(it, 10) else it }.joinToString(""))?.value

    /**
     * A train by number or name: its run now on the way (or the next one to start), checked against Google's live
     * departures. In fog trains run many hours late, so a run that should have ended up to [LATE_SEC] ago is still
     * looked for, and the next stops follow from where the train really is, not from the timetable.
     */
    suspend fun trainStatus(query: String): TrainStatus? = withContext(Dispatchers.IO) {
        val match = db.findTrain(fiveDigits(query), query) ?: return@withContext null
        val no = match.no
        val (days, route) = db.route(no)
        val halts = route.filterIndexed { i, s -> s.halt > 0 || i == 0 || i == route.lastIndex }
        if (halts.size < 2) return@withContext null
        val now = Clock.now()
        val runs = trainRuns(days, halts.first().depAbs, halts.last().arrAbs, now)
        fun epoch(start: LocalDate, absMin: Int) = start.atStartOfDay(GateEngine.IST).toEpochSecond() + absMin * 60L

        class Found(val run: LocalDate, val delaySec: Long, val pos: LatLng?, val platforms: Map<String, String>)
        // where a run is listed live: at its next two stops, or at its last ones when it should have ended by now
        fun askAt(run: LocalDate): List<PhatakDb.RouteStop> {
            val departs = halts.dropLast(1)
            return departs.filter { epoch(run, it.depAbs) >= now - 600 }.take(2).ifEmpty { departs.takeLast(2) }
        }
        val ask = runs.filter { epoch(it, halts.first().depAbs) - now < 6 * 3600 }.take(2)
        val boards = coroutineScope {
            ask.flatMap { askAt(it) }.distinctBy { it.code }.map { s ->
                async { s.code to runCatching { runInterruptible(Dispatchers.IO) { GoogleMaps.stationDepartures(s.name, s.code, s.pos) } }.getOrNull() }
            }.awaitAll().toMap()
        }
        val found = ask.firstNotNullOfOrNull { run ->
            val rows = askAt(run).mapNotNull { s ->
                val sched = epoch(run, s.depAbs)
                boards[s.code]?.filter { it.realtime && it.trainNo == no }
                    ?.map { it to it.estEpochSec - (it.schedEpochSec ?: sched) }
                    // the same train number runs every day: only the row of this day's run counts
                    ?.filter { (row, _) -> abs((row.schedEpochSec ?: row.estEpochSec) - sched) < 6 * 3600 }
                    ?.minByOrNull { (row, _) -> abs((row.schedEpochSec ?: row.estEpochSec) - sched) }?.let { s to it }
            }
            rows.firstOrNull()?.let { (_, r) ->
                Found(run, r.second, r.first.trainPos, rows.mapNotNull { (s, x) -> x.first.platform?.let { s.code to it } }.toMap())
            }
        }
        // without live data: the run the timetable has on the way now, else the next one
        val run = found?.run ?: runs.firstOrNull { epoch(it, halts.last().arrAbs) + 3600 >= now }
            ?: return@withContext TrainStatus(no, match.name, false, 0, null, emptyList(), match.exact, match.alternatives)
        val delay = found?.delaySec ?: 0L
        val next = halts.filter { epoch(run, it.depAbs) + delay >= now - 120 }.ifEmpty { listOf(halts.last()) }.take(3).map { s ->
            // the last stop has no departure: its time is the arrival
            val sched = epoch(run, if (s === halts.last()) s.arrAbs else s.depAbs)
            NextStop(s.name, s.code, sched, sched + delay, found?.platforms?.get(s.code))
        }
        val lastSeen = found?.let { f ->
            f.pos?.let { p -> db.nearbyStations(p, 15.0, 1).firstOrNull()?.name }
                ?: halts.lastOrNull { epoch(run, it.depAbs) + delay < now }?.name
        }
        TrainStatus(no, match.name, found != null, (delay / 60).toInt(), lastSeen, next, match.exact, match.alternatives)
    }

    companion object {
        /** how long after its timetable end a run may still be on the way */
        private const val LATE_SEC = 20 * 3600L

        /**
         * Start dates of the runs worth showing at [now], best first: those on the way by the timetable, those that
         * should have ended up to [LATE_SEC] ago but may be late, then the next one to start (up to a week ahead,
         * for weekly trains).
         */
        internal fun trainRuns(days: Int, firstDep: Int, lastArr: Int, now: Long): List<LocalDate> {
            fun epoch(start: LocalDate, absMin: Int) = start.atStartOfDay(GateEngine.IST).toEpochSecond() + absMin * 60L
            val today = Instant.ofEpochSecond(now).atZone(GateEngine.IST).toLocalDate()
            val all = (-6L..7L).map { today.plusDays(it) }.filter { (days shr (it.dayOfWeek.value - 1)) and 1 == 1 }
            val (onTheWay, late) = all.filter { epoch(it, firstDep) <= now && epoch(it, lastArr) + LATE_SEC >= now }
                .partition { epoch(it, lastArr) >= now }
            return onTheWay + late.sortedDescending() + listOfNotNull(all.firstOrNull { epoch(it, firstDep) > now })
        }
    }
}
