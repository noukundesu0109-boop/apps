package dev.nossam.zangyo.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RingLogTest {
    @Test
    fun aRingKeepsTheStartAndHowItEnded() {
        var log = RingLog.start(emptyList(), 1_000L, "起床", "昼勤")
        assertEquals(1, log.size)
        assertNull(log.single().endedAt)
        log = RingLog.closeOpen(log, 2_000L, RingLog.STOP)
        assertEquals(2_000L, log.single().endedAt)
        assertEquals("止めた", RingLog.label(log.single().end))
        log = RingLog.start(log, 3_000L, "出勤", "")
        log = RingLog.closeOpen(log, 4_000L, RingLog.SNOOZE)
        assertEquals("5分後", RingLog.label(log.last().end))
        log = RingLog.start(log, 5_000L, "移動", "")
        log = RingLog.closeOpen(log, 6_000L, RingLog.LOST)
        assertEquals("途中で消えた", RingLog.label(log.last().end))
        val again = RingLog.parse(RingLog.encode(log))
        assertEquals(listOf("止めた", "5分後", "途中で消えた"), again.map { RingLog.label(it.end) })
        assertEquals(listOf(1_000L, 3_000L, 5_000L), again.map { it.startedAt })
    }

    @Test
    fun anOldBackupWithoutARingLogDoesNotBreakAndANewOneKeepsTheLog() {
        assertTrue(RingLog.parse("""{"days":{},"adjust":{}}""").isEmpty())
        assertNull(RingLog.fromBackup("""{"days":{},"adjust":{}}"""))
        assertNull(RingLog.fromBackup("not json"))
        val stored = RingLog.start(emptyList(), 10L, "起床", "昼勤")
        val backup = org.json.JSONObject()
            .put("days", org.json.JSONObject())
            .put("adjust", org.json.JSONObject())
            .put("ringLog", org.json.JSONObject(RingLog.encode(stored)).getJSONArray("items"))
            .toString()
        val restored = RingLog.fromBackup(backup)
        assertEquals(1, restored!!.size)
        assertEquals("起床", restored.single().title)
        assertEquals(10L, restored.single().startedAt)
    }
}
