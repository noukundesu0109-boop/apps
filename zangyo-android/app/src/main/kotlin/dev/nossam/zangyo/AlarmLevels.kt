package dev.nossam.zangyo

import android.content.Context
import android.media.AudioManager
import dev.nossam.zangyo.plan.AlarmSound

/**
 * Holds the phone's alarm-stream level while this app is ringing or previewing,
 * then puts the original level back. The chosen percent is of the stream maximum,
 * so the loudness does not follow the phone's current alarm slider.
 */
internal object AlarmLevels {
    private val lock = Any()
    private var owner: String? = null
    private var saved: Int? = null

    fun devicePercent(context: Context): Int? {
        val audio = context.getSystemService(AudioManager::class.java) ?: return null
        return AlarmSound.devicePercent(
            audio.getStreamVolume(AudioManager.STREAM_ALARM),
            audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
        )
    }

    fun begin(context: Context, nextOwner: String, percent: Int) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val index = AlarmSound.streamIndex(percent, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM))
        synchronized(lock) {
            if (owner == null) saved = audio.getStreamVolume(AudioManager.STREAM_ALARM)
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
            val value = saved
            saved = null
            value
        }
        if (audio == null || restore == null) return
        try {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, restore, 0)
        } catch (_: SecurityException) {
        }
    }
}
