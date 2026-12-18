package dev.nossam.task.plan

import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * Cleaning list order used by the 掃除 tab and the すべて tab.
 * The effective day is the postponed date when one is set, otherwise done plus the cycle.
 * Items with no date stay at the end.
 */
object CleanSchedule {
    data class Item(
        val id: String,
        val category: String = "",
        val place: String = "",
        val task: String = "",
        val memo: String = "",
        val done: String? = null,
        val cycle: Int? = null,
        val shift: String? = null,
    )

    fun effectiveDate(item: Item): String? =
        MemoPlanner.shownDate(MemoPlanner.nextCleanDate(item.done, item.cycle), item.shift)?.toString()

    fun sort(items: List<Item>): List<Item> =
        items.sortedWith(compareBy<Item>({ effectiveDate(it) == null }, { effectiveDate(it) ?: "" }))

    fun filter(items: List<Item>, category: String, query: String): List<Item> {
        val needle = query.trim().lowercase()
        return items.filter { item ->
            (category == "すべて" || item.category == category) &&
                (needle.isEmpty() || "${item.place} ${item.task} ${item.memo}".lowercase().contains(needle))
        }
    }

    /** すべて tab: overdue, then soon, then later, then undated. Inside a group, earlier days come first. */
    fun allTabOrder(items: List<Item>, today: String): List<Item> {
        val todayDate = LocalDate.parse(today)
        return items.sortedWith(
            compareBy<Item>(
                { statusRank(effectiveDate(it), todayDate) },
                { daysUntil(effectiveDate(it), todayDate) ?: Long.MAX_VALUE },
            ),
        )
    }

    fun dayHeadings(items: List<Item>): List<String> {
        val ordered = sort(items)
        val dated = ordered.filter { effectiveDate(it) != null }
        val headings = dated.groupBy { effectiveDate(it) }.map { (date, rows) ->
            heading(date!!, rows.size)
        }
        val none = ordered.count { effectiveDate(it) == null }
        return if (none > 0) headings + "期限なし（${none}件）" else headings
    }

    fun heading(iso: String, count: Int): String {
        val date = try {
            LocalDate.parse(iso)
        } catch (_: DateTimeParseException) {
            return "期限なし（${count}件）"
        }
        val dow = listOf("月", "火", "水", "木", "金", "土", "日")[date.dayOfWeek.value - 1]
        return "${date.monthValue}/${date.dayOfMonth}($dow)（${count}件）"
    }

    private fun daysUntil(iso: String?, today: LocalDate): Long? {
        val date = iso?.let {
            try {
                LocalDate.parse(it)
            } catch (_: DateTimeParseException) {
                null
            }
        } ?: return null
        return date.toEpochDay() - today.toEpochDay()
    }

    private fun statusRank(iso: String?, today: LocalDate): Int {
        val days = daysUntil(iso, today) ?: return 3
        return when {
            days < 0 -> 0
            days <= 7 -> 1
            else -> 2
        }
    }
}
