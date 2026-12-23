package dev.nossam.zangyo.plan

import org.json.JSONObject

/**
 * In-app alarm loudness. A missing volume uses the phone's current alarm
 * level, or 80 when that level is unknown. While ringing, the level is never
 * below 50. A ramp starts at 30 and rises to the target. Ramp choices are 30, 60, or 120 seconds.
 */
object AlarmSound {
    const val DEFAULT_PERCENT = 80
    const val MIN_PERCENT = 50
    const val RAMP_START = 30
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

    fun floorPercent(percent: Int): Int = percent.coerceIn(MIN_PERCENT, 100)

    fun resolvedPercent(saved: Int?, devicePercent: Int?): Int {
        if (saved != null && saved in 0..100) return floorPercent(saved)
        if (devicePercent != null && devicePercent in 0..100) return floorPercent(devicePercent)
        return DEFAULT_PERCENT
    }

    /**
     * The phone level to put back. A ringing session keeps the saved level.
     * A leftover saved level is restored when nothing is ringing, so the next
     * alarm does not treat a reduced level as the phone's own volume.
     */
    fun volumeToRestore(savedIndex: Int?, ringing: Boolean): Int? {
        if (ringing || savedIndex == null || savedIndex < 0) return null
        return savedIndex
    }

    /** Loudness from 30 up to [target] while a ramp is on. After the duration, it stays at [target]. */
    fun percentAt(elapsedMs: Long, target: Int, ramp: Boolean, rampMs: Long): Int {
        val goal = floorPercent(target)
        if (!ramp || rampMs <= 0L || elapsedMs >= rampMs) return goal
        val start = RAMP_START.coerceAtMost(goal)
        if (elapsedMs <= 0L) return start
        val span = goal - start
        return (start + (span * elapsedMs + rampMs / 2) / rampMs).toInt().coerceIn(start, goal)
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
        if (asInt !in 0..100) return null
        return floorPercent(asInt)
    }

    private fun wholeChoice(raw: Any?): Int? {
        val number = raw as? Number ?: return null
        val value = number.toDouble()
        if (!value.isFinite() || value % 1.0 != 0.0) return null
        return value.toInt().takeIf { it in RAMP_CHOICES }
    }
}
