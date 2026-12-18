package dev.nossam.task.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZonedDateTime

class LeadAlarmTest {
    private val zone = MemoPlanner.ZONE

    @Test
    fun leadAlarmDefaultsToANormalNotice() {
        val old = parseBoard(
            """{"memos":[{"id":"m1","text":"病院","due":"2026-11-04","time":"18:30","done":null,"lead":10}]}""",
        )
        assertFalse(old.memos.single().leadAlarm)
        val now = ZonedDateTime.of(2026, 11, 4, 10, 0, 0, 0, zone)
        val lead = MemoPlanner.planLead(old, now).single()
        assertFalse(lead.leadAlarm)
        assertEquals("10分前", lead.detail)
        assertEquals("10分前", MemoPlanner.leadLabel(10))
    }

    @Test
    fun aMemoCanPlanTheAdvanceNoticeAsAnAlarmWithItsLabel() {
        val board = parseBoard(
            """
            {"memos":[{"id":"m1","text":"病院","due":"2026-11-04","time":"18:30","done":null,"lead":10,"leadAlarm":true}],
             "leadMinutes":10}
            """.trimIndent(),
        )
        assertTrue(board.memos.single().leadAlarm)
        val now = ZonedDateTime.of(2026, 11, 4, 10, 0, 0, 0, zone)
        val lead = MemoPlanner.planLead(board, now).single()
        val real = MemoPlanner.planAlerts(board, now).first { it.itemId == "m1" }
        assertTrue(lead.leadAlarm)
        assertFalse(real.leadAlarm)
        assertEquals("p|m|m1|2026-11-04|18:30", lead.id)
        assertEquals("10分前", lead.detail)
        assertEquals("10分前", MemoPlanner.leadLabel(lead.leadMinutes))
        assertEquals("18:30", lead.time)
        assertEquals("病院", lead.title)
        assertTrue(lead.triggerAtMillis < real.triggerAtMillis)
        assertTrue(lead.id != real.id)
    }

    @Test
    fun stoppingALeadAlarmDoesNotFinishTheMemoOrRemoveTheRealAlarm() {
        assertFalse(MemoPlanner.marksDone(AlarmStop.Other, doneOnStop = true, leadRing = true))
        assertFalse(MemoPlanner.marksDone(AlarmStop.DoneButton, doneOnStop = true, leadRing = true))
        assertTrue(MemoPlanner.marksDone(AlarmStop.Other, doneOnStop = true, leadRing = false))
        val json = """{"memos":[{"id":"m1","text":"病院","due":"2026-11-04","time":"18:30","done":null,"lead":10,"leadAlarm":true}]}"""
        val board = parseBoard(json)
        val now = ZonedDateTime.of(2026, 11, 4, 10, 0, 0, 0, zone)
        val before = MemoPlanner.planAlerts(board, now).map { it.id }
        assertTrue(before.any { it == "m|m1|2026-11-04|18:30" })
        val still = parseBoard(json)
        assertEquals(before, MemoPlanner.planAlerts(still, now).map { it.id })
        assertTrue(MemoPlanner.planLead(still, now).single().leadAlarm)
    }

    @Test
    fun theMemoEditorCanChooseNoticeOrAlarmAndKeepsItInTheSavedMemo() {
        val html = File(repoRoot(), "task-app/index.html").readText()
        assertTrue(html.contains("通知（今まで通り）"))
        assertTrue(html.contains("アラームで鳴らす"))
        assertTrue(html.contains("data-memo-lead-alarm"))
        assertTrue(html.contains("ld!==`0`"))
        assertTrue(html.contains("leadAlarm:e?.leadAlarm===!0"))
        assertTrue(html.contains("leadAlarm:la===!0&&ld!==`0`"))
        val saved = parseBoard(
            """{"memos":[{"id":"m1","text":"病院","due":"2026-11-04","time":"18:30","lead":15,"leadAlarm":true}]}""",
        )
        assertEquals(15, saved.memos.single().lead)
        assertTrue(saved.memos.single().leadAlarm)
        val again = parseBoard(
            """{"memos":[{"id":"m1","text":"病院","due":"2026-11-04","time":"18:30","lead":15,"leadAlarm":false}]}""",
        )
        assertFalse(again.memos.single().leadAlarm)
    }

    private fun repoRoot(): File {
        var dir = File("").absoluteFile
        repeat(8) {
            if (File(dir, "task-app/index.html").isFile) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }
}
