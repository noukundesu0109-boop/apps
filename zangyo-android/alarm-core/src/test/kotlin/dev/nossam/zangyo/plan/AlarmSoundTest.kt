package dev.nossam.zangyo.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmSoundTest {
    @Test
    fun missingSettingsUseThePhoneLevelOrEightyAndLeaveTheRampOff() {
        val missing = AlarmSound.parse(null)
        assertNull(missing.volumePercent)
        assertFalse(missing.ramp)
        assertEquals(30, missing.rampSeconds)
        val old = AlarmSound.parse("""{"days":{},"adjust":{}}""")
        assertNull(old.volumePercent)
        assertFalse(old.ramp)
        assertEquals(30, old.rampSeconds)
        assertEquals(40, AlarmSound.resolvedPercent(null, 40))
        assertEquals(80, AlarmSound.resolvedPercent(null, null))
        assertEquals(0, AlarmSound.resolvedPercent(0, 40))
        assertEquals(100, AlarmSound.resolvedPercent(100, 10))
    }

    @Test
    fun oddVolumeAndRampValuesFallBackToTheDefaults() {
        val sound = AlarmSound.parse(
            """{"alarmVolume":150,"alarmRamp":"yes","alarmRampSec":45}""",
        )
        assertNull(sound.volumePercent)
        assertFalse(sound.ramp)
        assertEquals(30, sound.rampSeconds)
        val kept = AlarmSound.parse(
            """{"alarmVolume":35,"alarmRamp":true,"alarmRampSec":120}""",
        )
        assertEquals(35, kept.volumePercent)
        assertTrue(kept.ramp)
        assertEquals(120, kept.rampSeconds)
        assertEquals(60, AlarmSound.parse("""{"alarmRampSec":60}""").rampSeconds)
    }

    @Test
    fun rampStartsQuietAndReachesTheChosenLevelAtTheEnd() {
        assertEquals(70, AlarmSound.percentAt(0, 70, ramp = false, rampMs = 30_000))
        assertEquals(0, AlarmSound.percentAt(0, 70, ramp = true, rampMs = 30_000))
        assertEquals(35, AlarmSound.percentAt(15_000, 70, ramp = true, rampMs = 30_000))
        assertEquals(70, AlarmSound.percentAt(30_000, 70, ramp = true, rampMs = 30_000))
        assertEquals(70, AlarmSound.percentAt(90_000, 70, ramp = true, rampMs = 60_000))
        assertEquals(1, AlarmSound.percentAt(1_000, 60, ramp = true, rampMs = 120_000))
    }

    @Test
    fun streamStepFollowsThePercentOfThePhoneMaximum() {
        assertEquals(0, AlarmSound.streamIndex(0, 15))
        assertEquals(8, AlarmSound.streamIndex(50, 15))
        assertEquals(15, AlarmSound.streamIndex(100, 15))
        assertEquals(0, AlarmSound.streamIndex(50, 0))
        assertEquals(80, AlarmSound.devicePercent(12, 15))
        assertNull(AlarmSound.devicePercent(1, 0))
    }
}
