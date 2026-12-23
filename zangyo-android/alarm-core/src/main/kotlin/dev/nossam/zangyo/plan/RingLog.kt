package dev.nossam.zangyo.plan

import org.json.JSONArray
import org.json.JSONObject

/**
 * Recent alarm rings kept on the phone. A preview is not a ring.
 * [end] is stop, snooze, or lost. An open ring has no end yet.
 */
object RingLog {
    const val KEEP = 40
    const val STOP = "stop"
    const val SNOOZE = "snooze"
    const val LOST = "lost"

    data class Entry(
        val startedAt: Long,
        val endedAt: Long?,
        val title: String,
        val detail: String,
        val end: String?,
    )

    fun parse(json: String?): List<Entry> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val root = JSONObject(json)
            val array = when {
                root.has("ringLog") -> root.optJSONArray("ringLog")
                root.has("items") -> root.optJSONArray("items")
                else -> null
            } ?: return emptyList()
            read(array)
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** A backup with no ring log is left alone. A present log replaces the stored one. */
    fun fromBackup(json: String?): List<Entry>? {
        if (json.isNullOrBlank()) return null
        return try {
            val root = JSONObject(json)
            if (!root.has("ringLog")) return null
            val array = root.optJSONArray("ringLog") ?: return emptyList()
            read(array)
        } catch (_: Exception) {
            null
        }
    }

    fun encode(entries: List<Entry>): String {
        val array = JSONArray()
        for (entry in entries.takeLast(KEEP)) array.put(write(entry))
        return JSONObject().put("items", array).toString()
    }

    fun start(entries: List<Entry>, startedAt: Long, title: String, detail: String): List<Entry> {
        val closed = closeOpen(entries, startedAt, LOST)
        return (closed + Entry(startedAt, null, title.ifBlank { "アラーム" }, detail, null)).takeLast(KEEP)
    }

    fun closeOpen(entries: List<Entry>, endedAt: Long, end: String): List<Entry> {
        val reason = if (end == STOP || end == SNOOZE || end == LOST) end else LOST
        return entries.map { entry ->
            if (entry.endedAt == null) entry.copy(endedAt = endedAt, end = reason) else entry
        }
    }

    fun label(end: String?): String = when (end) {
        STOP -> "止めた"
        SNOOZE -> "5分後"
        LOST -> "途中で消えた"
        else -> "鳴っている"
    }

    private fun read(array: JSONArray): List<Entry> {
        val out = ArrayList<Entry>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val started = item.optLong("startedAt", 0L)
            if (started <= 0L) continue
            val ended = if (item.has("endedAt") && !item.isNull("endedAt")) item.optLong("endedAt", 0L) else 0L
            val end = item.optString("end").takeIf { it == STOP || it == SNOOZE || it == LOST }
            out += Entry(
                startedAt = started,
                endedAt = ended.takeIf { it > 0L },
                title = item.optString("title").ifBlank { "アラーム" },
                detail = item.optString("detail"),
                end = end,
            )
        }
        return out.takeLast(KEEP)
    }

    private fun write(entry: Entry): JSONObject {
        val item = JSONObject()
            .put("startedAt", entry.startedAt)
            .put("title", entry.title)
            .put("detail", entry.detail)
        if (entry.endedAt != null) item.put("endedAt", entry.endedAt)
        if (entry.end != null) item.put("end", entry.end)
        return item
    }
}
