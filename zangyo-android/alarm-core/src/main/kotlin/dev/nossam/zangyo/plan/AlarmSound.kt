package dev.nossam.zangyo.plan

import org.json.JSONObject

/**
 * In-app alarm loudness. A missing volume uses the phone's current alarm
 * level, or 80 when that level is unknown. Ramp choices are 30, 60, or 120 seconds.
 */
object AlarmSound {
    const val DEFAULT_PERCENT = 80
    val RAMP_CHOICES = setOf(30, 60, 120)

    data class Settings(
        val volumePercent: Int?,
        val ramp: Boolean,
        val rampSeconds: Int,
    )

    fun parse(json: String?): Settings {
        if (json.isNullOrBlank()) return defaults()
        return try {
            parseRoot(JSONObject(json))
        } catch (_: Exception) {
            defaults()
        }
    }

    fun resolvedPercent(saved: Int?, devicePercent: Int?): Int {
        if (saved != null && saved in 0..100) return saved
        if (devicePercent != null && devicePercent in 0..100) return devicePercent
        return DEFAULT_PERCENT
    }

    /** Loudness from 0 up to [target] while a ramp is on. After the duration, it stays at [target]. */
    fun percentAt(elapsedMs: Long, target: Int, ramp: Boolean, rampMs: Long): Int {
        val goal = target.coerceIn(0, 100)
        if (!ramp || rampMs <= 0L || elapsedMs >= rampMs) return goal
        if (elapsedMs <= 0L) return 0
        return ((goal * elapsedMs + rampMs / 2) / rampMs).toInt().coerceIn(0, goal)
    }

    fun streamIndex(percent: Int, max: Int): Int {
        if (max <= 0) return 0
        val level = percent.coerceIn(0, 100)
        return ((level * max + 50) / 100).coerceIn(0, max)
    }

    fun devicePercent(volume: Int, max: Int): Int? {
        if (max <= 0 || volume < 0) return null
        return ((volume.coerceAtMost(max) * 100 + max / 2) / max).coerceIn(0, 100)
    }

    private fun defaults() = Settings(volumePercent = null, ramp = false, rampSeconds = 30)

    private fun parseRoot(root: JSONObject): Settings {
        val volume = wholePercent(root.opt("alarmVolume"))
        val ramp = root.opt("alarmRamp") == true
        val seconds = wholeChoice(root.opt("alarmRampSec")) ?: 30
        return Settings(volume, ramp, seconds)
    }

    private fun wholePercent(raw: Any?): Int? {
        val number = raw as? Number ?: return null
        val value = number.toDouble()
        if (!value.isFinite() || value % 1.0 != 0.0) return null
        val asInt = value.toInt()
        return asInt.takeIf { it in 0..100 }
    }

    private fun wholeChoice(raw: Any?): Int? {
        val number = raw as? Number ?: return null
        val value = number.toDouble()
        if (!value.isFinite() || value % 1.0 != 0.0) return null
        return value.toInt().takeIf { it in RAMP_CHOICES }
    }
}
