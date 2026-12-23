package com.phataklive.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Gates the app has already found, kept on the phone: they don't move, so they are shown at once on the next start
 * and stay when a map search fails or there is no internet. One the map has not listed for [KEEP_DAYS] is dropped.
 */
class GateStore(private val file: File, private val today: () -> Long = { Clock.now() / 86_400 }) {
    private class Entry(val gate: Gate, val seenDay: Long)
    private var entries: List<Entry>? = null

    private fun all(): List<Entry> = entries ?: runCatching {
        val a = JSONArray(file.readText())
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val gate = Gate(o.getString("name"), LatLng(o.getDouble("lat"), o.getDouble("lng")), o.optString("id").ifEmpty { null }, "maps")
            Entry(gate, o.getLong("day")).takeIf { today() - it.seenDay <= KEEP_DAYS }
        }
    }.getOrDefault(emptyList()).also { entries = it }     // no file yet, or a damaged one: start empty

    /** Known gates within [radiusKm] of [at]. */
    @Synchronized
    fun near(at: LatLng, radiusKm: Double): List<Gate> = all().map { it.gate }.filter { Geo.km(at, it.pos) <= radiusKm }

    /** Adds the gates a search just [found]; one already known is replaced by its newer entry. */
    @Synchronized
    fun add(found: List<Gate>) {
        if (found.isEmpty()) return
        val now = (all().filter { old -> found.none { it.sameAs(old.gate) } } + found.map { Entry(it, today()) }).takeLast(MAX)
        entries = now
        runCatching {
            val a = JSONArray()
            now.forEach { (g, day) ->
                a.put(JSONObject().put("name", g.name).put("lat", g.pos.lat).put("lng", g.pos.lng).put("id", g.placeId ?: "").put("day", day))
            }
            // written beside and swapped in, so a kill halfway leaves the old list whole
            val tmp = File(file.path + ".tmp")
            tmp.writeText(a.toString())
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    private operator fun Entry.component1() = gate
    private operator fun Entry.component2() = seenDay

    private companion object {
        const val MAX = 1500
        const val KEEP_DAYS = 90
    }
}
