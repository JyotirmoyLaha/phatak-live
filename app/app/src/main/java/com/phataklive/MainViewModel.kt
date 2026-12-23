package com.phataklive

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.phataklive.data.Clock
import com.phataklive.data.Fuzzy
import com.phataklive.data.Gate
import com.phataklive.data.GateStatus
import com.phataklive.data.GateStore
import com.phataklive.data.Geo
import com.phataklive.data.LatLng
import com.phataklive.data.PhatakDb
import com.phataklive.data.Station
import com.phataklive.data.StationBoard
import com.phataklive.gate.GateEngine
import com.phataklive.net.GoogleMaps
import com.phataklive.search.LiveSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume

enum class LocationAccess { UNKNOWN, GRANTED, DENIED, BLOCKED }

/** Preset search radii in Settings; any other value in range is a custom radius. */
val RADIUS_PRESETS_KM = listOf(10, 20)
const val MIN_RADIUS_KM = 1
/** extra live boards fetched for trains that only stop at stations farther away */
private const val FAR_BOARDS = 3
/** a fix this accurate (metres) is used without waiting for a better one */
private const val GOOD_FIX_M = 50f
/** an older last known position may be from another town */
private const val OLD_FIX_SEC = 2 * 3600L
/** Farther than this the nearby scan gets slow and the map lookups too thin to be useful: Find gate covers distant places. */
const val MAX_RADIUS_KM = 100
/** online data is fetched again after this long while the app is open */
private const val REFRESH_SEC = 180L
/** without a location or internet it is tried again sooner, so the app recovers by itself */
private const val RETRY_SEC = 30L
/** gates don't move: they are searched again after this long, or when the user has moved this far */
private const val GATE_SEARCH_SEC = 30 * 60L
private const val GATE_SEARCH_MOVE_KM = 1.0
/** searched gates are kept live this long, then only their times go on */
private const val SEARCH_LIVE_SEC = 30 * 60L

/** Messages are keys, not text, so the screen shows them in the language the user picked. */
sealed class Problem {
    data object NoInternet : Problem()
    data object Failed : Problem()
    data class NoGateFound(val query: String) : Problem()
    data class NoTrainFound(val query: String) : Problem()
}

data class UiState(
    // location
    val access: LocationAccess = LocationAccess.UNKNOWN,
    val gpsOff: Boolean = false,
    /** location is on, but the phone could not find where it is */
    val noFix: Boolean = false,
    val locating: Boolean = false,
    val user: LatLng? = null,
    val accuracyM: Float? = null,
    val address: String? = null,
    // settings
    val radiusKm: Int = 10,
    val lang: String = "English",
    /** "auto" | "light" | "dark" (ui.ThemeMode) */
    val theme: String = "auto",
    // automatic scan
    val stations: List<Station> = emptyList(),
    val gates: List<GateStatus> = emptyList(),
    val boards: List<StationBoard> = emptyList(),
    val loading: Boolean = false,
    val lastRefreshSec: Long? = null,
    val offline: Boolean = false,
    /** the map could not be searched for gates: an empty list does not mean there are none */
    val gatesUnsearched: Boolean = false,
    /** something unexpected went wrong in the last scan */
    val failed: Boolean = false,
    // gate search
    val gateQuery: String = "",
    val gateSearching: Boolean = false,
    val gateResults: List<GateStatus>? = null,
    val gateProblem: Problem? = null,
    val gateSuggestions: List<LiveSearch.Suggestion> = emptyList(),
    // train search
    val trainQuery: String = "",
    val trainSearching: Boolean = false,
    val train: LiveSearch.TrainStatus? = null,
    val trainProblem: Problem? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val db = PhatakDb.get(app)
    private val engine = GateEngine(db)
    private val search = LiveSearch(db)
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val store = GateStore(File(app.filesDir, "gates.json"))

    private val _state = MutableStateFlow(UiState(
        lang = prefs.getString("lang", defaultLang())!!,
        radiusKm = prefs.getInt("radius", 10).coerceIn(MIN_RADIUS_KM, MAX_RADIUS_KM),
        theme = prefs.getString("theme", "auto")!!,
    ))
    val state: StateFlow<UiState> = _state

    private var gates: List<Gate> = emptyList()
    private var live: Map<String, GateEngine.LiveBoard> = emptyMap()
    private var liveErrors: Map<String, String> = emptyMap()
    /** where, when and how wide the map was last searched for gates with success */
    private var gateSearch: Triple<LatLng, Long, Int>? = null
    private var placeAt: LatLng? = null
    private var lastAttemptSec = 0L

    /** the gates shown in Find gate, with their own live data: they keep ticking like the nearby ones */
    private class Found(val gates: List<Gate>, val live: Map<String, GateEngine.LiveBoard>, val stations: List<Station>, val sinceSec: Long, val fetchedSec: Long)
    private var found: Found? = null

    private var refreshJob: Job? = null
    private var gateJob: Job? = null
    private var foundJob: Job? = null
    private var suggestJob: Job? = null
    private var trainJob: Job? = null
    private val computing = Mutex()
    @Volatile private var foreground = true

    /** biases suggestions to India before the first location fix */
    private val INDIA_CENTRE = LatLng(22.9, 79.0)

    /** First launch follows the phone's language: Hindi or Bengali phones start in that language. */
    private fun defaultLang() = when (Locale.getDefault().language) { "hi" -> "Hindi"; "bn" -> "Bengali"; else -> "English" }

    init {
        // gate states tick every 10 s (no network); online data refreshes every 3 min while the app is open
        launchSafely({}) {
            while (isActive) {
                delay(10_000)
                if (!foreground) continue
                try {
                    tick()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // one failed tick must not stop the clock
                }
            }
        }
    }

    private suspend fun tick() {
        recompute()
        val s = _state.value
        val stale = now() - maxOf(s.lastRefreshSec ?: 0, lastAttemptSec) > if (s.user == null || s.offline) RETRY_SEC else REFRESH_SEC
        if (s.access == LocationAccess.GRANTED && stale && !s.loading) refresh()
        val f = found ?: return
        if (now() - f.fetchedSec > REFRESH_SEC && now() - f.sinceSec < SEARCH_LIVE_SEC && foundJob?.isActive != true) refreshFound(f)
    }

    private fun now() = Clock.now()

    /** Runs [block]; an unexpected error ends in [onError] (a message on screen), never in a crash. */
    private fun launchSafely(onError: () -> Unit, block: suspend CoroutineScope.() -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError()
        }
    }

    fun onForeground(fg: Boolean) {
        foreground = fg
        if (!fg) return
        val s = _state.value
        // what was on screen when the app was left can be long out of date: bring the times up to now at once
        launchSafely({}) { recompute() }
        if (s.access == LocationAccess.GRANTED && !s.loading &&
            (s.lastRefreshSec == null || now() - s.lastRefreshSec > REFRESH_SEC || s.gpsOff || s.noFix || s.offline)) refresh()
    }

    fun onLocationAccess(access: LocationAccess) {
        if (access == _state.value.access) return          // onResume reports GRANTED every time; onForeground handles refreshes
        _state.update { it.copy(access = access) }
        if (access == LocationAccess.GRANTED) refresh()
    }

    private fun hasPermission() = ContextCompat.checkSelfPermission(getApplication(), android.Manifest.permission.ACCESS_COARSE_LOCATION) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Search radius in km; the UI only offers [MIN_RADIUS_KM]..[MAX_RADIUS_KM], and anything else is clamped here too. */
    fun setRadius(km: Int) {
        val r = km.coerceIn(MIN_RADIUS_KM, MAX_RADIUS_KM)
        prefs.edit().putInt("radius", r).apply()
        _state.update { it.copy(radiusKm = r) }
        gateSearch = null
        refresh()
    }

    fun setLang(lang: String) {
        prefs.edit().putString("lang", lang).apply()
        _state.update { it.copy(lang = lang) }
    }

    fun setTheme(mode: String) {
        prefs.edit().putString("theme", mode).apply()
        _state.update { it.copy(theme = mode) }
    }

    // ------------------------------------------------------------------ location

    /**
     * Where the phone is. GPS, network and (Android 12+) fused location are asked together: GPS alone takes long or
     * fails indoors. A precise fix is used at once, a rough one after a short wait for a better one.
     */
    @SuppressLint("MissingPermission")
    private suspend fun currentLocation(): Location? {
        val lm = getApplication<Application>().getSystemService(LocationManager::class.java) ?: return null
        val providers = listOfNotNull(
            if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER else null, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER,
        ).filter { p -> runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) }
        if (providers.isEmpty()) return null
        fun ageSec(l: Location) = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000_000L
        // a provider the phone doesn't have, or one not allowed with approximate location, throws: skip it
        fun last() = providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }.minByOrNull { ageSec(it) }

        last()?.takeIf { ageSec(it) < 30 && it.accuracy <= GOOD_FIX_M }?.let { return it }
        var best: Location? = null
        coroutineScope {
            val fixes = Channel<Location?>(providers.size)
            providers.forEach { p -> launch { fixes.send(oneFix(lm, p)) } }
            withTimeoutOrNull(20_000) {
                for (n in providers.indices) {
                    val fix = if (best == null) fixes.receive() else withTimeoutOrNull(4_000) { fixes.receive() } ?: break
                    if (fix != null && fix.accuracy < (best?.accuracy ?: Float.MAX_VALUE)) best = fix
                    if ((best?.accuracy ?: Float.MAX_VALUE) <= GOOD_FIX_M) break
                }
            }
            coroutineContext.job.cancelChildren()
        }
        return best ?: last()?.takeIf { ageSec(it) < OLD_FIX_SEC }
    }

    @SuppressLint("MissingPermission")
    private suspend fun oneFix(lm: LocationManager, provider: String): Location? = suspendCancellableCoroutine { cont ->
        val signal = androidx.core.os.CancellationSignal()
        cont.invokeOnCancellation { signal.cancel() }
        try {
            LocationManagerCompat.getCurrentLocation(lm, provider, signal, ContextCompat.getMainExecutor(getApplication())) {
                if (cont.isActive) cont.resume(it)
            }
        } catch (e: RuntimeException) {
            if (cont.isActive) cont.resume(null)
        }
    }

    private fun locationEnabled(): Boolean =
        LocationManagerCompat.isLocationEnabled(getApplication<Application>().getSystemService(LocationManager::class.java))

    private suspend fun placeName(p: LatLng): String? = runInterruptible(Dispatchers.IO) {
        runCatching { GoogleMaps.placeName(p) }.getOrNull() ?: runCatching {
            @Suppress("DEPRECATION")
            Geocoder(getApplication(), Locale.ENGLISH).getFromLocation(p.lat, p.lng, 1)?.firstOrNull()?.let { a ->
                listOfNotNull(a.subLocality ?: a.locality, a.adminArea).distinct().joinToString(", ")
            }
        }.getOrNull()
    }

    // ------------------------------------------------------------------ automatic scan

    /** Scans again; [full] also looks for gates again (a pull or tap by the user), which the automatic refresh does rarely. */
    fun refresh(full: Boolean = false) {
        if (!hasPermission()) return
        refreshJob?.cancel()
        lastAttemptSec = now()
        val job = launchSafely({ _state.update { it.copy(failed = true) } }) { scan(full) }
        refreshJob = job
        // whatever way it ends, the spinner stops, unless a newer scan has taken over
        job.invokeOnCompletion { if (refreshJob === job) _state.update { it.copy(loading = false, locating = false) } }
    }

    private suspend fun scan(full: Boolean) = coroutineScope {
        _state.update { it.copy(loading = true, locating = true, gpsOff = !locationEnabled(), noFix = false, failed = false) }
        val loc = if (locationEnabled()) currentLocation() else null
        // without a new fix the last known place still gets fresh train times
        val user = loc?.let { LatLng(it.latitude, it.longitude) } ?: _state.value.user
        if (user == null) {
            _state.update { it.copy(noFix = !it.gpsOff) }
            return@coroutineScope
        }
        val radius = _state.value.radiusKm
        _state.update { it.copy(user = user, accuracyM = loc?.accuracy ?: it.accuracyM, locating = false) }
        val stations = withContext(Dispatchers.IO) { db.nearbyStations(user, radius.toDouble()) }
        _state.update { it.copy(stations = stations) }
        // gates found before are shown at once, also without internet
        gates = withContext(Dispatchers.IO) { store.near(user, radius.toDouble()) }
        if (gates.isNotEmpty()) recompute()
        if (placeAt.let { it == null || Geo.km(it, user) > 0.3 } || _state.value.address == null) launch {
            val place = placeName(user) ?: return@launch
            placeAt = user
            _state.update { it.copy(address = place) }
        }

        val findGates = full || gates.isEmpty() || gateSearch.let { g ->
            g == null || g.third != radius || now() - g.second > GATE_SEARCH_SEC || Geo.km(g.first, user) > GATE_SEARCH_MOVE_KM
        }
        val res = search.run(search.nearbyPlan(radius, stations, findGates), user, radius.toDouble())
        if (findGates && !res.gatesFailed) {
            withContext(Dispatchers.IO) { store.add(res.gates) }
            gates = withContext(Dispatchers.IO) { store.near(user, radius.toDouble()) }
            gateSearch = Triple(user, now(), radius)
        }
        keepLive(res.live)
        liveErrors = res.errors
        val offline = res.live.isEmpty() && (res.errors.isNotEmpty() || res.gatesFailed)
        _state.update {
            // "Updated" is only claimed when something really came in
            it.copy(offline = offline, gatesUnsearched = res.gatesFailed, lastRefreshSec = if (offline) it.lastRefreshSec else now())
        }
        recompute()
        // expresses that run through the nearby stations are listed live only at the stations where they stop
        if (res.live.isNotEmpty()) {
            val far = withContext(Dispatchers.Default) { engine.liveStationsFor(gates.map { it.pos }, live.keys, FAR_BOARDS) }
            if (far.isNotEmpty()) {
                keepLive(search.run(far.map { LiveSearch.Call.StationLive(it) }, user, radius.toDouble()).live)
                recompute()
            }
        }
    }

    /** Adds newly fetched boards; one that failed this time stays until the engine no longer counts it as live. */
    private fun keepLive(new: Map<String, GateEngine.LiveBoard>) {
        live = live.filterValues { now() - it.fetchedEpochSec <= GateEngine.LIVE_MAX_AGE_SEC } + new
    }

    /** Works out every shown gate and station for this moment. One at a time, so an older result never lands last. */
    private suspend fun recompute() = computing.withLock {
        val t = now()
        val s = _state.value
        val near = gates; val boardsLive = live; val errors = liveErrors; val f = found
        val user = s.user
        if (user == null && f == null) return@withLock
        val (statuses, boards, results) = withContext(Dispatchers.Default) {
            Triple(
                if (user == null) emptyList() else near.map { engine.gateStatus(it, user, boardsLive, t) }
                    .sortedWith(compareBy({ it.state.ordinal }, { it.distanceKm })),
                if (user == null) emptyList() else s.stations.take(6).map { engine.board(it, boardsLive[it.code], errors[it.code], t) },
                f?.gates?.map { engine.gateStatus(it, user, boardsLive + f.live, t) },
            )
        }
        _state.update {
            it.copy(gates = statuses, boards = boards, gateResults = if (f != null && f === found) results else it.gateResults)
        }
    }

    // ------------------------------------------------------------------ gate search

    fun setGateQuery(q: String) = _state.update { it.copy(gateQuery = q) }

    /** Suggestions under the search box, refreshed while the user types (after a short pause). */
    fun onGateTyping(q: String) {
        suggestJob?.cancel()
        if (q.trim().length < 3) {
            _state.update { it.copy(gateSuggestions = emptyList()) }
            return
        }
        suggestJob = launchSafely({}) {
            delay(350)
            val from = _state.value.user ?: INDIA_CENTRE
            val list = search.suggest(q, from)
            _state.update { it.copy(gateSuggestions = list) }
        }
    }

    fun searchGate(query: String) {
        if (query.isBlank()) return
        val q = query.trim()
        runGateSearch(q) { user ->
            val stations = withContext(Dispatchers.IO) { db.findStations(Fuzzy.placePart(q).ifBlank { q }, 2) }
            val res = search.run(search.gatePlan(q, stations), user, 30.0)
            Hits(search.rank(search.relevant(res.gates, q, stations), q, user).take(6), res.live, res.gatesFailed)
        }
    }

    fun pickSuggestion(s: LiveSearch.Suggestion) = when (s) {
        is LiveSearch.Suggestion.GatePlace -> runGateSearch(s.gate.name) { Hits(listOf(s.gate), emptyMap(), false) }
        is LiveSearch.Suggestion.NearStation -> runGateSearch(s.station.name) { user ->
            val res = search.run(search.stationGatePlan(s.station), user, 30.0)
            Hits(res.gates.sortedBy { Geo.km(s.station.pos, it.pos) }.take(6), res.live, res.gatesFailed)
        }
    }

    private class Hits(val gates: List<Gate>, val live: Map<String, GateEngine.LiveBoard>, val failed: Boolean)

    /**
     * Runs [find] for the gates to show, then fetches live trains near them and works out each gate's status. It
     * works without the user's location too: the search then covers India, and no distance is shown.
     */
    private fun runGateSearch(label: String, find: suspend (LatLng) -> Hits) {
        suggestJob?.cancel()
        gateJob?.cancel()
        foundJob?.cancel()
        found = null
        val from = _state.value.user ?: INDIA_CENTRE
        _state.update { it.copy(gateQuery = label, gateSuggestions = emptyList(), gateSearching = true, gateResults = null, gateProblem = null) }
        gateJob = launchSafely({ _state.update { it.copy(gateSearching = false, gateProblem = Problem.Failed) } }) {
            val hits = find(from)
            if (hits.gates.isEmpty()) {
                _state.update { it.copy(gateSearching = false, gateProblem = if (hits.failed) Problem.NoInternet else Problem.NoGateFound(label)) }
                return@launchSafely
            }
            // live data for the stations next to the found gates
            val near = withContext(Dispatchers.IO) {
                hits.gates.mapNotNull { g -> db.nearbyStations(g.pos, 10.0, 1).firstOrNull() }.distinctBy { it.code }.take(3)
            }
            val nearLive = hits.live + search.run(near.filter { it.code !in live && it.code !in hits.live }.map { LiveSearch.Call.StationLive(it) }, from, 30.0).live
            val far = withContext(Dispatchers.Default) { engine.liveStationsFor(hits.gates.map { it.pos }, live.keys + nearLive.keys, FAR_BOARDS) }
            val farLive = if (far.isEmpty()) emptyMap() else search.run(far.map { LiveSearch.Call.StationLive(it) }, from, 30.0).live
            found = Found(hits.gates, nearLive + farLive, near + far, now(), now())
            recompute()
            _state.update { it.copy(gateSearching = false) }
        }
    }

    /** Fetches the live boards of the searched gates again, so they stay as fresh as the nearby ones. */
    private fun refreshFound(f: Found) {
        foundJob = launchSafely({}) {
            val new = search.run(f.stations.map { LiveSearch.Call.StationLive(it) }, INDIA_CENTRE, 30.0).live
            if (found === f) {
                found = Found(f.gates, f.live + new, f.stations, f.sinceSec, now())
                recompute()
            }
        }
    }

    /** Clears the search box's results, and stops a search still running so its results can't pop back in. */
    fun clearGateSearch() {
        suggestJob?.cancel()
        gateJob?.cancel()
        foundJob?.cancel()
        found = null
        _state.update { it.copy(gateResults = null, gateQuery = "", gateProblem = null, gateSearching = false, gateSuggestions = emptyList()) }
    }

    // ------------------------------------------------------------------ train search

    fun searchTrain(query: String) {
        if (query.isBlank()) return
        trainJob?.cancel()
        _state.update { it.copy(trainQuery = query.trim(), trainSearching = true, train = null, trainProblem = null) }
        trainJob = launchSafely({ _state.update { it.copy(trainSearching = false, trainProblem = Problem.Failed) } }) {
            val r = search.trainStatus(query.trim())
            _state.update {
                if (r == null) it.copy(trainSearching = false, trainProblem = Problem.NoTrainFound(query.trim()))
                else it.copy(trainSearching = false, train = r)
            }
        }
    }

    fun clearTrain() {
        trainJob?.cancel()
        _state.update { it.copy(trainQuery = "", train = null, trainProblem = null, trainSearching = false) }
    }
}
