package com.nossam.smahobutton.logic

import kotlin.math.hypot

/**
 * A black-screen hold counts only after [holdMs] with the finger still down
 * and still inside the touch slop. A short tap or a swipe does not count.
 */
class BlankHold(
    private val holdMs: Long = HOLD_MS,
    private val slopPx: Float,
) {
    var armed: Boolean = false
        private set

    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L

    fun onDown(x: Float, y: Float, now: Long) {
        armed = true
        downX = x
        downY = y
        downAt = now
    }

    /** Returns true when the finger moved far enough to cancel the hold. */
    fun onMove(x: Float, y: Float): Boolean {
        if (!armed) return false
        if (hypot(x - downX, y - downY) > slopPx) {
            armed = false
            return true
        }
        return false
    }

    fun onUp() {
        armed = false
    }

    fun onHoldElapsed(now: Long): Boolean {
        if (!armed) return false
        if (now - downAt < holdMs) return false
        armed = false
        return true
    }

    companion object {
        const val HOLD_MS = 600L
    }
}
