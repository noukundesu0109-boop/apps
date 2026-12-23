package dev.nossam.zangyo

import android.content.Context
import dev.nossam.zangyo.plan.RingLog
import org.json.JSONArray
import org.json.JSONObject

internal object RingLogStore {
    private val lock = Any()

    fun start(context: Context, title: String, detail: String) {
        synchronized(lock) {
            val store = AlarmStore(context.applicationContext)
            val next = RingLog.start(RingLog.parse(store.readRingLog()), System.currentTimeMillis(), title, detail)
            store.writeRingLog(RingLog.encode(next))
        }
    }

    fun close(context: Context, end: String) {
        synchronized(lock) {
            val store = AlarmStore(context.applicationContext)
            val current = RingLog.parse(store.readRingLog())
            if (current.none { it.endedAt == null }) return
            store.writeRingLog(RingLog.encode(RingLog.closeOpen(current, System.currentTimeMillis(), end)))
        }
    }

    /** A ring left open after the process stopped is marked as ended in the middle. */
    fun closeLost(context: Context) {
        if (AlarmRingService.isRinging()) return
        close(context, RingLog.LOST)
    }

    fun json(context: Context): String {
        val entries = synchronized(lock) { RingLog.parse(AlarmStore(context.applicationContext).readRingLog()) }
        val array = JSONArray()
        for (entry in entries.asReversed()) {
            array.put(
                JSONObject()
                    .put("startedAt", entry.startedAt)
                    .put("endedAt", entry.endedAt ?: JSONObject.NULL)
                    .put("title", entry.title)
                    .put("detail", entry.detail)
                    .put("end", entry.end ?: JSONObject.NULL)
                    .put("label", RingLog.label(entry.end)),
            )
        }
        return array.toString()
    }

    fun withBackup(context: Context, content: String): String {
        return try {
            val root = JSONObject(content)
            val entries = synchronized(lock) { RingLog.parse(AlarmStore(context.applicationContext).readRingLog()) }
            val array = JSONArray(RingLog.encode(entries).let { JSONObject(it).getJSONArray("items").toString() })
            root.put("ringLog", array)
            root.toString()
        } catch (_: Exception) {
            content
        }
    }

    fun importBackup(context: Context, text: String) {
        val entries = RingLog.fromBackup(text) ?: return
        synchronized(lock) {
            AlarmStore(context.applicationContext).writeRingLog(RingLog.encode(entries))
        }
    }
}
