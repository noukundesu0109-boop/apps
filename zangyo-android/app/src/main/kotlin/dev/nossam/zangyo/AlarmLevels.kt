package dev.nossam.zangyo

import android.content.Context
import android.media.AudioManager
import dev.nossam.zangyo.plan.AlarmSound

/**
 * Holds the phone's alarm-stream level while this app is ringing or previewing,
 * then puts the original level back. The original index is also written to the
 * phone, so a stop in the middle of a ring can still restore it later.
 */
internal object AlarmLevels {
    private val lock = Any()
    private var owner: String? = null
    private var saved: Int? = null
    private const val PREFS = "zangyo-alarm-volume"
    private const val KEY = "savedIndex"

    fun devicePercent(context: Context): Int? {
        val audio = context.getSystemService(AudioManager::class.java) ?: return null
        return AlarmSound.devicePercent(
            audio.getStreamVolume(AudioManager.STREAM_ALARM),
            audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
        )
    }

    /** Puts back a level left behind when ringing or a preview stopped without restoring. */
    fun restoreIfIdle(context: Context) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val restore = synchronized(lock) {
            if (owner != null) return
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!prefs.contains(KEY)) return
            val value = prefs.getInt(KEY, -1)
            prefs.edit().remove(KEY).commit()
            saved = null
            AlarmSound.volumeToRestore(value, ringing = false)
        } ?: return
        try {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, restore, 0)
        } catch (_: SecurityException) {
        }
    }

    fun begin(context: Context, nextOwner: String, percent: Int) {
        restoreIfIdle(context)
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val index = AlarmSound.streamIndex(AlarmSound.floorPercent(percent), audio.getStreamMaxVolume(AudioManager.STREAM_ALARM))
        synchronized(lock) {
            if (owner == null) {
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val current = audio.getStreamVolume(AudioManager.STREAM_ALARM)
                val original = if (prefs.contains(KEY)) prefs.getInt(KEY, current) else current
                prefs.edit().putInt(KEY, original).commit()
                saved = original
            }
            owner = nextOwner
        }
        try {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, index, 0)
        } catch (_: SecurityException) {
        }
    }

    /** Puts the phone level back only when [nextOwner] still owns the session. */
    fun end(context: Context, nextOwner: String) {
        val audio = context.getSystemService(AudioManager::class.java)
        val restore = synchronized(lock) {
            if (owner != nextOwner) return
            owner = null
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val value = saved ?: if (prefs.contains(KEY)) prefs.getInt(KEY, -1) else null
            saved = null
            prefs.edit().remove(KEY).commit()
            value
        }
        if (audio == null || restore == null || restore < 0) return
        try {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, restore, 0)
        } catch (_: SecurityException) {
        }
    }
}
