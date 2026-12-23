package dev.nossam.zangyo.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupPlanTest {
    @Test
    fun aRealAlarmGetsABackupThreeMinutesLater() {
        val backup = BackupPlan.forAlarm("s|1", 1_000L, "起床", "昼勤", "day")
        assertEquals("b|s|1", BackupPlan.backupId(backup!!.originalId))
        assertEquals(1_000L + 3 * 60 * 1000L, backup.backupAt)
        assertEquals(3 * 60 * 1000L, BackupPlan.DELAY_MS)
    }

    @Test
    fun snoozeAndTheBackupItselfDoNotGetAnotherBackup() {
        assertNull(BackupPlan.forAlarm("z|1", 1_000L, "起床", "5分後", "snooze"))
        assertNull(BackupPlan.forAlarm("b|s|1", 1_000L, "起床", "昼勤", BackupPlan.SOURCE))
        assertTrue(BackupPlan.wantsBackup("day"))
        assertFalse(BackupPlan.wantsBackup("snooze"))
    }

    @Test
    fun aFiredAlarmKeepsItsBackupAndASkippedFutureAlarmDropsIt() {
        val fired = BackupPlan.Backup("s|fired", 1_000L, 1_000L + BackupPlan.DELAY_MS, "起床", "昼勤")
        val skipped = BackupPlan.Backup("s|skip", 50_000L, 50_000L + BackupPlan.DELAY_MS, "出勤", "昼勤")
        val kept = BackupPlan.keepFired(listOf(fired, skipped), scheduledOriginalIds = emptySet(), nowMillis = 2_000L)
        assertEquals(listOf("s|fired"), kept.map { it.originalId })
        val stillScheduled = BackupPlan.keepFired(listOf(fired), setOf("s|fired"), nowMillis = 2_000L)
        assertTrue(stillScheduled.isEmpty())
    }

    @Test
    fun aBackupThatArrivesWhileTheAlarmIsRingingDoesNotReplaceIt() {
        assertTrue(BackupPlan.ignoreWhileRinging(BackupPlan.SOURCE, ringing = true))
        assertFalse(BackupPlan.ignoreWhileRinging(BackupPlan.SOURCE, ringing = false))
        assertFalse(BackupPlan.ignoreWhileRinging("day", ringing = true))
    }
}
