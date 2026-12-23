package dev.nossam.task.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CleanScheduleTest {
    @Test
    fun shiftedCleaningSortsByThePostponedDateOnTheCleanListAndTheAllTab() {
        val items = listOf(
            item("late", done = "2026-12-01", cycle = 29, shift = "2026-12-30"),
            item("moved", done = "2026-12-01", cycle = 20, shift = "2026-12-22"),
            item("plain", done = "2026-12-01", cycle = 27),
            item("open", done = null, cycle = null),
        )
        assertEquals(listOf("moved", "plain", "late", "open"), CleanSchedule.sort(items).map { it.id })
        assertEquals(listOf("moved", "plain", "late", "open"), CleanSchedule.allTabOrder(items, "2026-12-10").map { it.id })
        assertEquals("2026-12-22", CleanSchedule.effectiveDate(items[1]))
        assertEquals("2026-12-28", CleanSchedule.effectiveDate(items[2]))
    }

    @Test
    fun dayViewGroupsByTheEffectiveDateWithWeekdayAndCount() {
        val items = listOf(
            item("a", done = "2026-12-01", cycle = 40, shift = "2026-12-28", place = "居間"),
            item("b", done = "2026-12-01", cycle = 10, shift = "2026-12-28", place = "台所"),
            item("c", done = "2026-12-01", cycle = 21, shift = "2026-12-28", place = "窓"),
            item("d", done = "2026-12-01", cycle = 19),
            item("e", done = null, cycle = null, place = "倉庫"),
        )
        assertEquals(
            listOf("12/20(日)（1件）", "12/28(月)（3件）", "期限なし（1件）"),
            CleanSchedule.dayHeadings(items),
        )
    }

    @Test
    fun categoryAndSearchStillApplyBeforeTheDayGroups() {
        val items = listOf(
            item("a", category = "1階", place = "居間", task = "床", done = "2026-12-01", cycle = 27, shift = "2026-12-28"),
            item("b", category = "2階", place = "居間", task = "窓", done = "2026-12-01", cycle = 27, shift = "2026-12-28"),
            item("c", category = "1階", place = "台所", task = "床", done = "2026-12-01", cycle = 19),
        )
        val floor = CleanSchedule.filter(items, "1階", "")
        assertEquals(listOf("12/20(日)（1件）", "12/28(月)（1件）"), CleanSchedule.dayHeadings(floor))
        val search = CleanSchedule.filter(items, "すべて", "居間")
        assertEquals(listOf("a", "b"), CleanSchedule.sort(search).map { it.id })
        assertEquals(listOf("12/28(月)（2件）"), CleanSchedule.dayHeadings(search))
    }

    @Test
    fun thePageSortsByShiftAndOffersADayGrouping() {
        val html = File(repoRoot(), "task-app/index.html").readText()
        assertTrue(html.contains("due:(/^\\d{4}-\\d{2}-\\d{2}$/.test(e.shift||``)?e.shift:null)||it(e)"))
        assertTrue(html.contains("\"data-clean-view\":`list`"))
        assertTrue(html.contains("\"data-clean-view\":`day`"))
        assertTrue(html.contains("data-clean-days"))
        assertTrue(html.contains("St(g.date),`（`,g.rows.length,`件）`"))
        assertTrue(html.contains("`期限なし（`,none.length,`件）`"))
        assertTrue(html.contains("e.item.category===d"))
        assertTrue(html.contains("e.item.place} ${'$'}{e.item.task} ${'$'}{e.item.memo}"))
    }

    private fun item(
        id: String,
        category: String = "1階",
        place: String = "居間",
        task: String = "床",
        memo: String = "",
        done: String?,
        cycle: Int?,
        shift: String? = null,
    ) = CleanSchedule.Item(id, category, place, task, memo, done, cycle, shift)

    private fun repoRoot(): File {
        var dir = File("").absoluteFile
        repeat(8) {
            if (File(dir, "task-app/index.html").isFile) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }
}
