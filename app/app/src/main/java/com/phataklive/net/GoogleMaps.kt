package com.phataklive.net

import com.phataklive.data.Clock
import com.phataklive.data.Gate
import com.phataklive.data.Geo
import com.phataklive.data.LatLng
import com.phataklive.data.LiveDeparture
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Reads the JSON that google.com/search?tbm=map returns to the Maps web client (no API key).
 * Unofficial and undocumented: the layout was verified on 2026-11-13 and can change.
 */
object GoogleMaps {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)      // a connection that only trickles can't hold up the whole scan
        .build()

    /** The service refused or answered with something that is not map data (too many requests, a consent page). */
    class Refused(message: String) : IOException(message)

    private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/130.0 Mobile Safari/537.36"

    data class Place(val name: String, val pos: LatLng, val categories: List<String>, val placeId: String?, val address: String?)

    /** One map search; a dropped connection is tried once more when it failed quickly. */
    private fun fetch(query: String, near: LatLng?, spanMeters: Int): JSONArray {
        val started = System.nanoTime()
        return try {
            fetchOnce(query, near, spanMeters)
        } catch (e: IOException) {
            if (e is Refused || Thread.currentThread().isInterrupted || System.nanoTime() - started > 6_000_000_000L) throw e
            Thread.sleep(400)
            fetchOnce(query, near, spanMeters)
        }
    }

    private fun fetchOnce(query: String, near: LatLng?, spanMeters: Int): JSONArray {
        val q = URLEncoder.encode(query, "UTF-8")
        val pb = if (near != null)
            "&pb=!4m12!1m3!1d$spanMeters!2d${near.lng}!3d${near.lat}!2m3!1f0!2f0!3f0!3m2!1i1024!2i768!4f13.1!7i20!10b1"
        else ""
        val req = Request.Builder()
            .url("https://www.google.com/search?tbm=map&hl=en&gl=in&q=$q$pb")
            .header("User-Agent", UA)
            .header("Accept-Language", "en-IN,en;q=0.9")
            .build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw Refused("Google Maps HTTP ${r.code}")
            r.headers.getDate("Date")?.let { Clock.sync(it.time / 1000) }
            var text = r.body?.string().orEmpty().substringBefore("/*\"\"*/")
            if (text.startsWith(")]}'")) text = text.substring(4)
            return try { JSONArray(text.trim()) } catch (e: JSONException) { throw Refused("Google Maps: unexpected answer") }
        }
    }

    /**
     * Places matching [query] around [near]. Google only biases by location, so with a [radiusKm] results are
     * distance-filtered; with `null` (typed searches) a place anywhere in India is kept. Google corrects spelling
     * ("bali raliway crosing" finds Bally Railway Crossing).
     */
    fun searchPlaces(query: String, near: LatLng, radiusKm: Double?): List<Place> {
        val data = fetch(query, near, ((radiusKm ?: 30.0) * 2000).toInt().coerceIn(2000, 60000))
        fun place(p: JSONArray?): Place? {
            p ?: return null
            val name = p.at(11) as? String ?: return null
            val lat = (p.at(9, 2) as? Number)?.toDouble() ?: return null
            val lng = (p.at(9, 3) as? Number)?.toDouble() ?: return null
            val pos = LatLng(lat, lng)
            if (radiusKm != null && Geo.km(near, pos) > radiusKm) return null
            val cats = (p.at(13) as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { a.optString(it, null) } } ?: emptyList()
            // unnamed spots are listed as "537H+294 Railway gate": the code means nothing to a reader
            return Place(name.replace(leadingPlusCode, "").ifBlank { name }, pos, cats, p.at(78) as? String, p.at(39) as? String)
        }
        // a query naming one place gets that place's card instead of a list
        val list = data.at(0, 1) as? JSONArray
        val found = (0 until (list?.length() ?: 0)).mapNotNull { place(list!!.at(it, 14) as? JSONArray) }
        return found.ifEmpty { listOfNotNull(place(data.at(6) as? JSONArray)) }
    }

    private val gateWords = Regex(
        // "LC" alone is too short to trust ("LC Gupta Clinic"): it needs a gate word or number after it, or nothing else
        "(level\\s*crossing|\\bl\\.?\\s?c\\.?\\s*[-/#:.]?\\s*(gate|no\\b|number|xing|crossing|phatak|\\d)|^\\s*l\\.?\\s?c\\.?\\s*$|" +
            "rail(way)?\\s*(gate|crossing|phatak)|phatak|crossing\\s*gate|label\\s*crossing|" +
            // the same words as people write them on the map in Hindi and Bengali
            "रेल(वे)?\\s*(गेट|फाटक|क्रॉसिंग)|फाटक|लेवल\\s*क्रॉसिंग|রেল(ওয়ে|ওয়ে)?\\s*(গেট|ফটক|ফাটক|ক্রসিং)|ফাটক|লেভেল\\s*ক্রসিং)",
        RegexOption.IGNORE_CASE,
    )

    // Things that contain the words above but are not level crossings: station entrances ("New Delhi Railway Station
    // Gate No. 2"), streets named after a gate ("Railway Gate Rd"), and shops or stops nearby.
    private val notAGate = Regex(
        "(\\bstation\\b|\\broad\\b|\\brd\\b|\\bstreet\\b|\\bst\\.?$|\\blane\\b|\\bmarg\\b|\\bcolony\\b|\\bnagar\\b|\\bmetro\\b|" +
            "\\bbus\\b|\\bstop\\b|\\bhotel\\b|school\\b|\\bmarket\\b|\\bbaza+r\\b|\\bhaat\\b|\\bshop\\b|\\bstore\\b|\\bapartment|\\bsociety\\b|\\bparking\\b|" +
            "\\bclinic\\b|\\bhospital\\b|\\bdr\\.?\\s|\\badvocate\\b|\\bmedical\\b|\\bcollege\\b|" +
            // the road goes over or under the track there: nothing closes
            "fly\\s*over|over\\s*bridge|under\\s*(pass|bridge)|\\btunnel\\b|\\brob\\b|\\brub\\b)",
        RegexOption.IGNORE_CASE,
    )

    /** True for names of rail gates / level crossings ("LC gate no 24", "Rail Phatak"), not "Gateway Hotel" or "Railway Gate Rd". */
    fun isGateName(name: String): Boolean = gateWords.containsMatchIn(name) && !notAGate.containsMatchIn(name)

    /** Rail gates (level crossings) Google Maps knows around [near]. Fails only when no search got an answer. */
    fun searchGates(near: LatLng, radiusKm: Double): List<Gate> {
        val found = ArrayList<Gate>()
        val queries = listOf("railway gate", "level crossing", "railway crossing gate", "rail phatak")
        var failed = 0
        for (q in queries) {
            val places = try {
                searchPlaces(q, near, radiusKm)
            } catch (e: IOException) {
                if (++failed == queries.size || Thread.currentThread().isInterrupted) throw e
                continue
            }
            for (p in places) {
                if (!isGateName(p.name)) continue
                val gate = Gate(p.name, p.pos, p.placeId, "maps")
                if (found.none { it.sameAs(gate) }) found += gate
            }
        }
        return found
    }

    private val leadingPlusCode = Regex("^[23456789CFGHJMPQRVWX]{4,8}\\+[23456789CFGHJMPQRVWX]{2,3},? +")
    private val plusCode = Regex("^[23456789CFGHJMPQRVWX]{4,8}\\+[23456789CFGHJMPQRVWX]{2,3},? (.+)$")

    /** Place name for a coordinate: Google labels it "7MRV+2P Bolpur, West Bengal" (plus code + locality). */
    fun placeName(p: LatLng): String? {
        fun walk(n: Any?): Sequence<String> = when (n) {
            is JSONArray -> (0 until n.length()).asSequence().flatMap { walk(n.opt(it)) }
            is String -> sequenceOf(n)
            else -> emptySequence()
        }
        return walk(fetch("${p.lat},${p.lng}", null, 0)).firstNotNullOfOrNull { plusCode.matchEntire(it)?.groupValues?.get(1) }
    }

    /** Which search finds a station's card, so the next refresh asks once: index in the list below, or NO_CARD. */
    private val cardQuery = ConcurrentHashMap<String, Pair<Int, Long>>()
    private const val NO_CARD = -1
    private const val NO_CARD_RETRY_SEC = 30 * 60
    /** a card farther than this from the station belongs to another one of the same name (Rajnagar, Pandoli, ...) */
    private const val SAME_STATION_KM = 3.0

    /** The Maps card with live trains of the station called [name] at [pos]. */
    private fun stationCard(name: String, code: String, pos: LatLng): JSONArray? {
        val plain = name.replace(Regex("\\s*\\(.*?\\)"), "")
        // no single search finds every station: each of these finds some that the others miss
        val searches = listOf(
            "$plain railway station" to pos, "$plain railway station $code" to pos, "$plain station" to pos, "$plain railway station" to null,
        )
        val (known, since) = cardQuery[code] ?: (null to 0L)
        if (known == NO_CARD && Clock.now() - since < NO_CARD_RETRY_SEC) return null
        val order = searches.indices.sortedBy { if (it == known) -1 else it }
        for (i in order) {
            val (q, near) = searches[i]
            val list = fetch(q, near, 20_000).at(0, 1) as? JSONArray ?: continue
            val card = (0 until list.length()).mapNotNull { list.at(it, 14) as? JSONArray }
                .filter { it.at(62, 1, 0, 2) != null }
                .mapNotNull { c ->
                    val lat = (c.at(9, 2) as? Number)?.toDouble() ?: return@mapNotNull null
                    val lng = (c.at(9, 3) as? Number)?.toDouble() ?: return@mapNotNull null
                    c to Geo.km(pos, LatLng(lat, lng))
                }.filter { it.second <= SAME_STATION_KM }.minByOrNull { it.second }?.first ?: continue
            cardQuery[code] = i to Clock.now()
            return card
        }
        cardQuery[code] = NO_CARD to Clock.now()
        return null
    }

    /** Live departures Google shows on the Maps card of the station at [pos]. */
    fun stationDepartures(stationName: String, stationCode: String, pos: LatLng): List<LiveDeparture> {
        val trains = stationCard(stationName, stationCode, pos)?.at(62, 1, 0, 2) as? JSONArray ?: return emptyList()
        val out = ArrayList<LiveDeparture>()
        for (i in 0 until trains.length()) {
            val t = trains.optJSONArray(i) ?: continue
            val name = t.at(1, 0, 0) as? String ?: continue
            val row = t.at(1, 0, 3, 0) as? JSONArray ?: continue
            val dep = row.optJSONArray(0) ?: continue
            val est = (dep.at(0, 0) as? Number)?.toLong() ?: continue
            val sched = (dep.at(6, 0) as? Number)?.toLong()
            val flag = dep.at(4) as? Number
            val lat = (dep.at(10, 1, 0, 0, 1, 2) as? Number)?.toDouble()
            val lng = (dep.at(10, 1, 0, 0, 1, 3) as? Number)?.toDouble()
            val posTs = (dep.at(10, 1, 0, 0, 2) as? Number)?.toLong()
            val platform = (0 until row.length()).map { row.opt(it) }.filterIsInstance<String>()
                .firstOrNull { it.startsWith("Platform", ignoreCase = true) }
            out += LiveDeparture(
                trainNo = t.at(5, 0, 1, 0) as? String,
                trainName = name,
                estEpochSec = est,
                schedEpochSec = sched,
                realtime = flag != null,
                platform = platform,
                trainPos = if (lat != null && lng != null) LatLng(lat, lng) else null,
                trainPosEpochSec = posTs,
            )
        }
        return out
    }
}

/** Safe nested index into Google's positional JSON arrays. */
internal fun JSONArray.at(vararg path: Int): Any? {
    var node: Any? = this
    for (i in path) {
        val a = node as? JSONArray ?: return null
        if (i < 0 || i >= a.length() || a.isNull(i)) return null
        node = a.get(i)
    }
    return node
}
