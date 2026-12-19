package com.nossam.smahobutton.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlankHoldTest {
    @Test
    fun shortTapDoesNotReveal() {
        val hold = BlankHold(slopPx = 8f)
        hold.onDown(10f, 10f, 0L)
        hold.onUp()
        assertFalse(hold.onHoldElapsed(600L))
    }

    @Test
    fun swipeCancelsHold() {
        val hold = BlankHold(slopPx = 8f)
        hold.onDown(10f, 10f, 0L)
        assertTrue(hold.onMove(30f, 10f))
        assertFalse(hold.onHoldElapsed(600L))
    }

    @Test
    fun stillHoldRevealsAtSixHundredMs() {
        val hold = BlankHold(slopPx = 8f)
        hold.onDown(10f, 10f, 0L)
        assertFalse(hold.onMove(12f, 11f))
        assertFalse(hold.onHoldElapsed(599L))
        assertTrue(hold.onHoldElapsed(600L))
    }
}
