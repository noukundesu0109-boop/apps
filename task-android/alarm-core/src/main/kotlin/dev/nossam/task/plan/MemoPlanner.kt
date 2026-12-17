package dev.nossam.task.plan

import org.json.JSONArray
import org.json.JSONObject
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException

/**
 * Memos already have an optional date (`due`). A time is optional.
 * An alarm is scheduled only when the memo is not done and both a date and a
 * valid time are set, on that same calendar day in Asia/Tokyo.
 */
object MemoPlanner {
    val ZONE: ZoneId = ZoneId.of("Asia/Tokyo")
    const val SNOOZE_MINUTES = 5
    private const val HORIZON_YEARS = 2L

    fun snoozeTrigger(nowMillis: Long, minutes: Int = SNOOZE_MINUTES): Long =
        nowMillis + minutes * 60_000L

    /**
     * A "later" snooze stays only while the same occurrence is still waiting.
     * Records saved before the original time was stored stay until the item is
     * gone or marked done.
     */
    fun keepSnooze(board: TaskBoard, hold: SnoozeHold): Boolean {
        if (hold.itemId.isBlank()) return true
        val slot = occurrence(board, hold.kind, hold.itemId, hold.tabId) ?: return false
        if (slot.done) return false
        val origDate = hold.origDate?.takeIf { it.isNotBlank() }
        val origTime = hold.origTime?.takeIf { it.isNotBlank() }
        if (origDate == null || origTime == null) return true
        if (slot.date != origDate || slot.time != origTime) return false
        val trigger = occurrenceMillis(slot.date, slot.time) ?: return false
        return trigger <= hold.atMillis
    }

    fun keepSnoozes(board: TaskBoard, holds: List<SnoozeHold>): List<SnoozeHold> =
        holds.filter { keepSnooze(board, it) }

    /** The alarm that is ringing should stop once that occurrence is no longer due. */
    fun ringStillMatches(board: TaskBoard, kind: String, itemId: String, tabId: String, date: String, time: String): Boolean {
        if (itemId.isBlank()) return true
        val slot = occurrence(board, kind, itemId, tabId) ?: return false
        if (slot.done) return false
        if (date.isBlank() || time.isBlank()) return true
        return slot.date == date && slot.time == time
    }

    fun sameSnoozeItem(kind: String, itemId: String, tabId: String, otherKind: String, otherId: String, otherTab: String): Boolean {
        if (kind != otherKind || itemId.isBlank() || itemId != otherId) return false
        if (tabId.isNotBlank() && otherTab.isNotBlank() && tabId != otherTab) return false
        return true
    }

    private fun occurrence(board: TaskBoard, kind: String, itemId: String, tabId: String): Occurrence? {
        return when (kind) {
            KIND_MEMO -> {
                val memo = board.memos.find { it.id == itemId } ?: return null
                Occurrence(memo.due, memo.time, memo.done)
            }
            KIND_CLEAN -> {
                val item = board.cleaning.find { it.id == itemId } ?: return null
                Occurrence(shownDate(nextCleanDate(item.done, item.cycle), item.shift)?.toString(), item.time, false)
            }
            KIND_BOUSAI -> {
                val item = board.bousai.find { it.id == itemId } ?: return null
                val date = shownDate(parseDate(item.due), item.shift)?.toString()
                Occurrence(date, item.time, date == null)
            }
            else -> {
                val car = board.cars.find { it.id == itemId && (tabId.isBlank() || it.tabId == tabId) }
                if (car != null) {
                    return Occurrence(shownDate(nextCarDate(car.done, car.months), car.shift)?.toString(), car.time, false)
                }
                val extra = board.extras.find { it.id == itemId && (tabId.isBlank() || it.tabId == tabId) } ?: return null
                Occurrence(shownDate(extraNatural(extra), extra.shift)?.toString(), extra.time, false)
            }
        }
    }

    private fun occurrenceMillis(date: String?, time: String?): Long? {
        val day = parseDate(date) ?: return null
        val clock = parseTime(time) ?: return null
        return day.atTime(clock).atZone(ZONE).toInstant().toEpochMilli()
    }

    fun plan(memos: List<MemoEntry>, now: ZonedDateTime): List<PlannedMemoAlarm> {
        val nowZ = now.withZoneSameInstant(ZONE)
        val nowInstant = nowZ.toInstant()
        val limit = nowZ.plusYears(HORIZON_YEARS).toInstant()
        val out = ArrayList<PlannedMemoAlarm>()
        for (memo in memos) {
            if (memo.done) continue
            val date = parseDate(memo.due) ?: continue
            val time = parseTime(memo.time) ?: continue
            val whenAt = date.atTime(time).atZone(ZONE)
            val instant = whenAt.toInstant()
            if (!instant.isAfter(nowInstant) || instant.isAfter(limit)) continue
            val title = memo.text.trim().ifEmpty { "メモ" }
            out += PlannedMemoAlarm(
                id = "m|${memo.id}|${date}|${memo.time}",
                triggerAtMillis = instant.toEpochMilli(),
                date = date.toString(),
                time = memo.time!!,
                title = title,
                detail = "${formatJapaneseDate(date)} ${memo.time}",
                itemId = memo.id,
                kind = KIND_MEMO,
            )
        }
        return out.sortedWith(compareBy({ it.triggerAtMillis }, { it.id }))
    }

    fun markedDates(memos: List<MemoEntry>): Set<String> =
        memos.mapNotNull { parseDate(it.due)?.toString() }.toSet()

    fun entriesOn(memos: List<MemoEntry>, iso: String): List<MemoEntry> {
        if (parseDate(iso) == null) return emptyList()
        return memos.filter { it.due == iso }.sortedWith(
            compareBy<MemoEntry> { if (parseTime(it.time) == null) 1 else 0 }
                .thenBy { it.time ?: "" }
                .thenBy { it.text },
        )
    }

    fun formatJapaneseDate(date: LocalDate): String {
        val dow = listOf("日", "月", "火", "水", "木", "金", "土")[date.dayOfWeek.value % 7]
        return "${date.monthValue}月${date.dayOfMonth}日（$dow）"
    }

    /** Next clean date: a recorded done-date plus a finite cycle, including 0 days. */
    fun nextCleanDate(done: String?, cycle: Int?): LocalDate? {
        val date = parseDate(done) ?: return null
        if (cycle == null) return null
        return try {
            date.plusDays(cycle.toLong())
        } catch (_: DateTimeException) {
            null
        }
    }

    /**
     * Next car date: done-date plus a non-zero month count.
     * The day is clamped the same way as the web app (`jt`), so Jan 31 plus one month is Feb 28 or 29.
     * Km-only items have no month count and therefore no calendar date.
     */
    fun nextCarDate(done: String?, months: Int?): LocalDate? {
        val date = parseDate(done) ?: return null
        if (months == null || months == 0) return null
        return try {
            addMonthsClamped(date, months)
        } catch (_: DateTimeException) {
            null
        }
    }

    fun addMonthsClamped(date: LocalDate, months: Int): LocalDate {
        val total = date.year * 12L + (date.monthValue - 1) + months
        val year = Math.floorDiv(total, 12L).toInt()
        val monthIndex = Math.floorMod(total, 12L).toInt()
        val length = YearMonth.of(year, monthIndex + 1).lengthOfMonth()
        return LocalDate.of(year, monthIndex + 1, minOf(date.dayOfMonth, length))
    }

    /**
     * The next date strictly after [from].
     * Months keep the day of [origin], so Jan 31 plus one month is the end of February,
     * and the month after that returns to the 31st when the month has one.
     */
    fun stepAfter(origin: LocalDate, repeat: String, every: Int, from: LocalDate): LocalDate {
        val step = every.coerceAtLeast(1)
        return when (repeat) {
            REPEAT_DAY -> from.plusDays(step.toLong())
            REPEAT_WEEK -> from.plusDays(7L * step)
            else -> {
                var k = 1
                var candidate = addMonthsClamped(origin, step)
                while (!candidate.isAfter(from) && k < 2400) {
                    k += 1
                    candidate = addMonthsClamped(origin, k * step)
                }
                candidate
            }
        }
    }

    /**
     * Day and week keep their interval. `month` is one month.
     * `months`, and a legacy month count with no repeat, use every or months.
     */
    fun dailyInterval(repeat: String?, every: Int?, months: Int? = null): Pair<String, Int> {
        val count = every?.takeIf { it >= 1 }
        val monthCount = months?.takeIf { it >= 1 }
        return when (repeat) {
            REPEAT_DAY -> REPEAT_DAY to (count ?: 1)
            REPEAT_WEEK -> REPEAT_WEEK to (count ?: 1)
            REPEAT_MONTH -> REPEAT_MONTH to 1
            REPEAT_MONTHS -> REPEAT_MONTH to (count ?: monthCount ?: 1)
            else -> REPEAT_MONTH to (monthCount ?: 1)
        }
    }

    /** 毎日 / 毎週 / 毎月 when the interval is 1, otherwise N日ごと / N週ごと / Nか月ごと. */
    fun dailyLabel(repeat: String?, every: Int?, months: Int? = null): String {
        val (unit, n) = dailyInterval(repeat, every, months)
        return when (unit) {
            REPEAT_DAY -> if (n == 1) "毎日" else "${n}日ごと"
            REPEAT_WEEK -> if (n == 1) "毎週" else "${n}週ごと"
            else -> if (n == 1) "毎月" else "${n}か月ごと"
        }
    }

    /**
     * After 「やった」. Plan basis steps from the original date, so a 1st postponed to the 3rd
     * still comes back on the 1st. Done basis starts from the day it was finished.
     * A result that is still today or earlier moves forward until it is in the future.
     * The step is N days, 7N days, or N months.
     */
    fun advanceDaily(
        planned: LocalDate?,
        series: LocalDate?,
        repeat: String,
        every: Int,
        basis: String,
        today: LocalDate,
    ): AdvancedDaily {
        val (unit, step) = dailyInterval(repeat, every, null)
        val origin = series ?: planned ?: today
        if (basis == BASIS_DONE) {
            val next = if (unit == REPEAT_DAY || unit == REPEAT_WEEK) {
                stepAfter(today, unit, step, today)
            } else {
                addMonthsClamped(today, step)
            }
            return AdvancedDaily(next, today)
        }
        val cursor = planned ?: origin
        var next = stepAfter(origin, unit, step, cursor)
        var guard = 0
        while (!next.isAfter(today) && guard < 2400) {
            next = stepAfter(origin, unit, step, next)
            guard += 1
        }
        return AdvancedDaily(next, origin)
    }

    /** Stored planned date for a repeating item, otherwise the old done-plus-months date. */
    fun extraNatural(item: ExtraEntry): LocalDate? {
        if (item.repeat != null) return parseDate(item.due) ?: nextCarDate(item.done, item.months)
        return nextCarDate(item.done, item.months)
    }

    /** A postponed date replaces only the current occurrence. */
    fun shownDate(natural: LocalDate?, shift: String?): LocalDate? = parseDate(shift) ?: natural

    /** Memo rings unless turned off. Every other tab rings only when the setting is on. */
    fun ringsOn(board: TaskBoard, key: String): Boolean {
        val value = board.rings[key]
        return if (key == KIND_MEMO) value != false else value == true
    }

    /** Color keys present on each date. Kinds already removed by the user are absent from [board]. */
    fun marks(board: TaskBoard): Map<String, Set<String>> {
        val out = LinkedHashMap<String, LinkedHashSet<String>>()
        fun add(date: LocalDate?, kind: String) {
            if (date == null) return
            out.getOrPut(date.toString()) { LinkedHashSet() }.add(kind)
        }
        for (memo in board.memos) add(parseDate(memo.due), KIND_MEMO)
        for (item in board.cleaning) add(shownDate(nextCleanDate(item.done, item.cycle), item.shift), KIND_CLEAN)
        for (item in board.bousai) add(shownDate(parseDate(item.due), item.shift), KIND_BOUSAI)
        for (item in board.cars) add(shownDate(nextCarDate(item.done, item.months), item.shift), KIND_CAR)
        for (item in board.extras) add(shownDate(extraNatural(item), item.shift), extraKind(item.tabId))
        return out
    }

    /** Every dated item on [iso], timed ones first, then untimed. */
    fun itemsOn(board: TaskBoard, iso: String): List<DayItem> {
        if (parseDate(iso) == null) return emptyList()
        val items = ArrayList<DayItem>()
        for (memo in board.memos) {
            if (memo.due != iso) continue
            items += DayItem(KIND_MEMO, memo.id, memo.text, time = memo.time, done = memo.done, label = "メモ")
        }
        for (item in board.cleaning) {
            if (shownDate(nextCleanDate(item.done, item.cycle), item.shift)?.toString() != iso) continue
            items += DayItem(KIND_CLEAN, item.id, item.title, time = item.time, tabId = "clean", label = "掃除", shifted = parseDate(item.shift) != null)
        }
        for (item in board.bousai) {
            if (shownDate(parseDate(item.due), item.shift)?.toString() != iso) continue
            items += DayItem(KIND_BOUSAI, item.id, item.title, time = item.time, tabId = "bousai", label = "防災", shifted = parseDate(item.shift) != null)
        }
        for (item in board.cars) {
            if (shownDate(nextCarDate(item.done, item.months), item.shift)?.toString() != iso) continue
            items += DayItem(KIND_CAR, item.id, item.title, time = item.time, tabId = item.tabId, label = "車", shifted = parseDate(item.shift) != null)
        }
        for (item in board.extras) {
            if (shownDate(extraNatural(item), item.shift)?.toString() != iso) continue
            items += DayItem(extraKind(item.tabId), item.id, item.title, time = item.time, tabId = item.tabId, label = item.tabName, shifted = parseDate(item.shift) != null)
        }
        return items.sortedWith(
            compareBy<DayItem> { if (parseTime(it.time) == null) 1 else 0 }
                .thenBy { it.time ?: "" }
                .thenBy { it.title }
                .thenBy { it.kind }
                .thenBy { it.id },
        )
    }

    /** Today's unfinished items, timed ones first. Done items are left out. */
    fun openItemsOn(board: TaskBoard, iso: String): List<DayItem> =
        itemsOn(board, iso).filter { !it.done }

    /**
     * Home-screen list. Not-done items from today through the end of the 7th day,
     * plus older not-done items. An item without a time counts as 0:00 that day.
     */
    fun widgetWindow(board: TaskBoard, now: ZonedDateTime): List<WidgetEntry> {
        val today = now.withZoneSameInstant(ZONE).toLocalDate()
        val last = today.plusDays(6)
        val entries = ArrayList<WidgetEntry>()
        eachDated(board) { date, item ->
            if (item.done || date.isAfter(last)) return@eachDated
            val clock = item.time?.takeIf { parseTime(it) != null }
            val at = date.atTime(parseTime(clock) ?: LocalTime.MIDNIGHT).atZone(ZONE)
            val name = if (item.kind == KIND_MEMO || item.label.isBlank()) item.title else "${item.label} ${item.title}"
            entries += WidgetEntry(item, date, at, clock.orEmpty(), name)
        }
        return entries.sortedWith(
            compareBy<WidgetEntry> { it.at.toInstant() }
                .thenBy { it.item.title }
                .thenBy { it.item.kind }
                .thenBy { it.item.id },
        )
    }

    fun widgetRows(board: TaskBoard, now: ZonedDateTime): List<WidgetRow> {
        val today = now.withZoneSameInstant(ZONE).toLocalDate()
        val rows = ArrayList<WidgetRow>()
        var shown: LocalDate? = null
        for (entry in widgetWindow(board, now)) {
            if (entry.date != shown) {
                rows += WidgetRow.Header(widgetDateLabel(entry.date, today))
                shown = entry.date
            }
            rows += WidgetRow.Item(entry)
        }
        return rows
    }

    fun widgetDateLabel(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "今日"
        today.plusDays(1) -> "明日"
        else -> {
            val dow = listOf("月", "火", "水", "木", "金", "土", "日")[date.dayOfWeek.value - 1]
            "${date.monthValue}/${date.dayOfMonth}($dow)"
        }
    }

    /** Next redraw: midnight, when the week window slides, and never later than one hour. */
    fun nextWidgetRefresh(board: TaskBoard, now: ZonedDateTime): ZonedDateTime {
        val nowZ = now.withZoneSameInstant(ZONE)
        val hour = nowZ.plusHours(1)
        val midnight = nowZ.toLocalDate().plusDays(1).atStartOfDay(ZONE)
        val soon = if (midnight.isBefore(hour)) midnight else hour
        return if (widgetWindow(board, nowZ).isEmpty()) soon else soon
    }

    private fun eachDated(board: TaskBoard, block: (LocalDate, DayItem) -> Unit) {
        for (memo in board.memos) {
            val date = parseDate(memo.due) ?: continue
            block(date, DayItem(KIND_MEMO, memo.id, memo.text, time = memo.time, done = memo.done, label = "メモ"))
        }
        for (item in board.cleaning) {
            val date = shownDate(nextCleanDate(item.done, item.cycle), item.shift) ?: continue
            block(date, DayItem(KIND_CLEAN, item.id, item.title, time = item.time, tabId = "clean", label = "掃除", shifted = parseDate(item.shift) != null))
        }
        for (item in board.bousai) {
            val date = shownDate(parseDate(item.due), item.shift) ?: continue
            block(date, DayItem(KIND_BOUSAI, item.id, item.title, time = item.time, tabId = "bousai", label = "防災", shifted = parseDate(item.shift) != null))
        }
        for (item in board.cars) {
            val date = shownDate(nextCarDate(item.done, item.months), item.shift) ?: continue
            block(date, DayItem(KIND_CAR, item.id, item.title, time = item.time, tabId = item.tabId, label = "車", shifted = parseDate(item.shift) != null))
        }
        for (item in board.extras) {
            val date = shownDate(extraNatural(item), item.shift) ?: continue
            block(date, DayItem(extraKind(item.tabId), item.id, item.title, time = item.time, tabId = item.tabId, label = item.tabName, shifted = parseDate(item.shift) != null))
        }
    }

    /**
     * Full-screen alarms. Memos ring by default. Other tabs ring only when that
     * tab is switched on and the item has a time. The date is the postponed one
     * when this occurrence was moved.
     */
    fun planAlerts(board: TaskBoard, now: ZonedDateTime): List<PlannedMemoAlarm> {
        val memoAlarms = if (ringsOn(board, KIND_MEMO)) plan(board.memos, now) else emptyList()
        val nowZ = now.withZoneSameInstant(ZONE)
        val nowInstant = nowZ.toInstant()
        val limit = nowZ.plusYears(2).toInstant()
        val extra = ArrayList<PlannedMemoAlarm>()
        fun add(ringKey: String, idPrefix: String, id: String, title: String, date: LocalDate?, timeText: String?, silent: Boolean = false) {
            if (!ringsOn(board, ringKey)) return
            val time = parseTime(timeText) ?: return
            val day = date ?: return
            val instant = day.atTime(time).atZone(ZONE).toInstant()
            if (!instant.isAfter(nowInstant) || instant.isAfter(limit)) return
            extra += PlannedMemoAlarm(
                id = "$idPrefix|$id|$day|$timeText",
                triggerAtMillis = instant.toEpochMilli(),
                date = day.toString(),
                time = timeText!!,
                title = title.ifBlank { "予定" },
                detail = "${formatJapaneseDate(day)} $timeText",
                itemId = id,
                kind = when (idPrefix) {
                    "c" -> KIND_CLEAN
                    "b" -> KIND_BOUSAI
                    else -> "tab"
                },
                tabId = ringKey,
                silent = silent,
            )
        }
        for (item in board.cleaning) {
            add("clean", "c", item.id, item.title, shownDate(nextCleanDate(item.done, item.cycle), item.shift), item.time)
        }
        for (item in board.bousai) {
            add("bousai", "b", item.id, item.title, shownDate(parseDate(item.due), item.shift), item.time)
        }
        for (item in board.cars) {
            add(item.tabId, "t", item.id, item.title, shownDate(nextCarDate(item.done, item.months), item.shift), item.time)
        }
        for (item in board.extras) {
            add(item.tabId, "t", item.id, item.title, shownDate(extraNatural(item), item.shift), item.time, silent = !item.sound)
        }
        return (memoAlarms + extra).sortedWith(compareBy({ it.triggerAtMillis }, { it.id }))
    }

    /** The next timed item still ahead today, among tabs that ring. */
    fun nextToday(board: TaskBoard, now: ZonedDateTime): PlannedMemoAlarm? {
        val today = now.withZoneSameInstant(ZONE).toLocalDate().toString()
        return planAlerts(board, now).firstOrNull { it.date == today }
    }

    /** A sounding notice before the usual alarm. Minutes come from the memo, or from the shared setting. */
    fun planLead(board: TaskBoard, now: ZonedDateTime): List<PlannedMemoAlarm> {
        val nowMillis = now.withZoneSameInstant(ZONE).toInstant().toEpochMilli()
        val out = ArrayList<PlannedMemoAlarm>()
        for (alarm in planAlerts(board, now)) {
            val minutes = leadFor(board, alarm)
            if (minutes <= 0) continue
            val at = alarm.triggerAtMillis - minutes * 60_000L
            if (at <= nowMillis) continue
            val rings = alarm.kind == KIND_MEMO &&
                board.memos.firstOrNull { it.id == alarm.itemId }?.leadAlarm == true
            out += alarm.copy(
                id = "p|${alarm.id}",
                triggerAtMillis = at,
                detail = leadLabel(minutes),
                leadMinutes = minutes,
                leadAlarm = rings,
            )
        }
        return out
    }

    fun leadFor(board: TaskBoard, alarm: PlannedMemoAlarm): Int {
        if (alarm.silent) return 0
        if (alarm.kind == KIND_MEMO) {
            val own = board.memos.firstOrNull { it.id == alarm.itemId }?.lead
            if (own != null && own in LEAD_CHOICES) return own
        }
        return if (board.leadMinutes in LEAD_CHOICES) board.leadMinutes else DEFAULT_LEAD
    }

    fun leadLabel(minutes: Int): String = if (minutes == 60) "1時間前" else "${minutes}分前"

    fun nextTaskText(alarm: PlannedMemoAlarm): String = "${alarm.time} ${alarm.title}"

    fun nextTaskNotice(alarm: PlannedMemoAlarm): String = "次のタスク ${nextTaskText(alarm)}"

    fun extraKind(tabId: String) = "x:$tabId"

    /** One morning notification. Done memos are omitted. Null when the day has nothing to list. */
    fun dailySummary(board: TaskBoard, iso: String): DailySummary? {
        val date = parseDate(iso) ?: return null
        val lines = itemsOn(board, iso).filter { it.kind != KIND_MEMO || !it.done }.map { summaryLine(it) }
        if (lines.isEmpty()) return null
        return DailySummary(
            title = "${formatJapaneseDate(date)}の予定",
            body = lines.joinToString("\n"),
        )
    }

    /**
     * Next daily-summary instant in Asia/Tokyo.
     * Today at [timeText] when that moment is still ahead, otherwise tomorrow.
     * Missing or invalid times use 06:00.
     */
    fun nextSummaryAt(now: ZonedDateTime, timeText: String? = null): ZonedDateTime {
        val time = parseTime(timeText) ?: LocalTime.of(6, 0)
        val nowZ = now.withZoneSameInstant(ZONE)
        var at = nowZ.toLocalDate().atTime(time).atZone(ZONE)
        if (!at.isAfter(nowZ)) at = at.plusDays(1)
        return at
    }

    private fun summaryLine(item: DayItem): String {
        val prefix = when (item.kind) {
            KIND_MEMO -> if (item.time != null) "${item.time} " else "時刻なし "
            else -> if (item.time != null) "${item.time} ${item.label} " else "${item.label} "
        }
        return (prefix + item.title).trim()
    }

    const val KIND_MEMO = "memo"
    const val KIND_CLEAN = "clean"
    const val KIND_BOUSAI = "bousai"
    const val KIND_CAR = "car"
    const val REPEAT_DAY = "day"
    const val REPEAT_WEEK = "week"
    const val REPEAT_MONTH = "month"
    const val REPEAT_MONTHS = "months"
    const val BASIS_PLAN = "plan"
    const val BASIS_DONE = "done"
    const val DEFAULT_LEAD = 10
    const val LATER_MINUTES = 10
    val LEAD_CHOICES = setOf(0, 5, 10, 15, 30, 60)

    /**
     * Whether stopping the alarm should also mark the item done.
     * A lead alarm only warns ahead of time, so stopping it never finishes the memo.
     */
    fun marksDone(stop: AlarmStop, doneOnStop: Boolean, leadRing: Boolean = false): Boolean {
        if (leadRing) return false
        return when (stop) {
            AlarmStop.DoneButton -> true
            AlarmStop.Later -> false
            AlarmStop.Other -> doneOnStop
        }
    }

    fun parseTime(text: String?): LocalTime? {
        if (text == null || !TIME.matches(text)) return null
        val hour = text.substring(0, 2).toInt()
        val minute = text.substring(3, 5).toInt()
        if (hour !in 0..23 || minute !in 0..59) return null
        return LocalTime.of(hour, minute)
    }

    fun parseDate(text: String?): LocalDate? {
        if (text == null || !ISO_DATE.matches(text)) return null
        return try {
            LocalDate.parse(text)
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

data class SnoozeHold(
    val id: String,
    val atMillis: Long,
    val kind: String,
    val itemId: String,
    val tabId: String = "",
    val origDate: String? = null,
    val origTime: String? = null,
)

private data class Occurrence(val date: String?, val time: String?, val done: Boolean)

data class MemoEntry(
    val id: String,
    val text: String,
    val due: String?,
    val time: String?,
    val done: Boolean,
    val lead: Int? = null,
    val leadAlarm: Boolean = false,
)

enum class AlarmStop { DoneButton, Later, Other }

data class PlannedMemoAlarm(
    val id: String,
    val triggerAtMillis: Long,
    val date: String,
    val time: String,
    val title: String,
    val detail: String,
    val itemId: String = "",
    val kind: String = MemoPlanner.KIND_MEMO,
    val tabId: String = "",
    val leadMinutes: Int = 0,
    val leadAlarm: Boolean = false,
    val sourceDate: String = "",
    val sourceTime: String = "",
    val silent: Boolean = false,
)

data class AdvancedDaily(val due: LocalDate, val series: LocalDate)

data class TaskBoard(
    val memos: List<MemoEntry> = emptyList(),
    val cleaning: List<CleanEntry> = emptyList(),
    val bousai: List<BousaiEntry> = emptyList(),
    val cars: List<CarEntry> = emptyList(),
    val extras: List<ExtraEntry> = emptyList(),
    val rings: Map<String, Boolean> = emptyMap(),
    val leadMinutes: Int = MemoPlanner.DEFAULT_LEAD,
    val nextTaskNotice: Boolean = true,
    val doneOnStop: Boolean = false,
)

data class CleanEntry(
    val id: String,
    val title: String,
    val done: String?,
    val cycle: Int?,
    val shift: String? = null,
    val time: String? = null,
)

data class BousaiEntry(
    val id: String,
    val title: String,
    val due: String?,
    val shift: String? = null,
    val time: String? = null,
)

data class CarEntry(
    val id: String,
    val tabId: String,
    val title: String,
    val done: String?,
    val months: Int?,
    val shift: String? = null,
    val time: String? = null,
)

data class ExtraEntry(
    val tabId: String,
    val tabName: String,
    val id: String,
    val title: String,
    val done: String?,
    val months: Int?,
    val shift: String? = null,
    val time: String? = null,
    val repeat: String? = null,
    val every: Int? = null,
    val basis: String? = null,
    val due: String? = null,
    val series: String? = null,
    val sound: Boolean = true,
)

sealed class WidgetRow {
    data class Header(val label: String) : WidgetRow()
    data class Item(val entry: WidgetEntry) : WidgetRow()
}

data class WidgetEntry(
    val item: DayItem,
    val date: LocalDate,
    val at: ZonedDateTime,
    val timeText: String,
    val titleText: String,
)

data class DayItem(
    val kind: String,
    val id: String,
    val title: String,
    val time: String? = null,
    val done: Boolean = false,
    val tabId: String? = null,
    val label: String = "",
    val shifted: Boolean = false,
)

data class DailySummary(
    val title: String,
    val body: String,
)

private val ISO_DATE = Regex("""^\d{4}-\d{2}-\d{2}$""")
private val REPEATS = setOf(
    MemoPlanner.REPEAT_DAY,
    MemoPlanner.REPEAT_WEEK,
    MemoPlanner.REPEAT_MONTH,
    MemoPlanner.REPEAT_MONTHS,
)
private val TIME = Regex("""^\d{2}:\d{2}$""")

fun parseMemos(json: String): List<MemoEntry> = parseBoard(json).memos

private val REMOVABLE = setOf(MemoPlanner.KIND_CLEAN, MemoPlanner.KIND_BOUSAI, MemoPlanner.KIND_CAR)

fun parseBoard(json: String): TaskBoard {
    val root = try {
        JSONObject(json)
    } catch (_: Exception) {
        return TaskBoard()
    }
    val removed = HashSet<String>()
    root.optJSONArray("removed")?.let { array ->
        for (i in 0 until array.length()) {
            val kind = array.optString(i)
            if (kind in REMOVABLE) removed += kind
        }
    }
    val memos = root.optJSONArray("memos")?.let { readMemos(it) } ?: emptyList()
    val cleaning = if (MemoPlanner.KIND_CLEAN in removed) {
        emptyList()
    } else {
        readCleaning(root.optJSONArray("cleaning"))
    }
    val bousai = if (MemoPlanner.KIND_BOUSAI in removed) {
        emptyList()
    } else {
        readBousai(root.optJSONArray("bousai"))
    }
    val cars = if (MemoPlanner.KIND_CAR in removed) {
        emptyList()
    } else {
        readCars(root.optJSONArray("tabs"))
    }
    return TaskBoard(
        memos = memos,
        cleaning = cleaning,
        bousai = bousai,
        cars = cars,
        extras = readExtras(root.optJSONArray("tabs")),
        rings = readRings(root.optJSONObject("rings")),
        leadMinutes = readLead(root.opt("leadMinutes")) ?: MemoPlanner.DEFAULT_LEAD,
        nextTaskNotice = if (root.has("nextTaskNotice") && root.opt("nextTaskNotice") is Boolean) {
            root.getBoolean("nextTaskNotice")
        } else {
            true
        },
        doneOnStop = root.has("doneOnStop") && root.opt("doneOnStop") is Boolean && root.getBoolean("doneOnStop"),
    )
}

private fun readCleaning(array: JSONArray?): List<CleanEntry> {
    if (array == null) return emptyList()
    val out = ArrayList<CleanEntry>(array.length())
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val place = item.optString("place").trim()
        val task = item.optString("task").trim()
        val title = listOf(place, task).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { "掃除" }
        val done = item.optString("done").takeIf { MemoPlanner.parseDate(it) != null }
        out += CleanEntry(
            id = item.optString("id").ifBlank { "c$i" },
            title = title,
            done = done,
            cycle = jsonWholeNumber(item, "cycle"),
            shift = item.optString("shift").takeIf { MemoPlanner.parseDate(it) != null },
            time = item.optString("time").takeIf { MemoPlanner.parseTime(it) != null },
        )
    }
    return out
}

private fun readBousai(array: JSONArray?): List<BousaiEntry> {
    if (array == null) return emptyList()
    val out = ArrayList<BousaiEntry>(array.length())
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val name = item.optString("item").trim().ifEmpty { "防災グッズ" }
        val qty = item.optString("qty").trim()
        val title = if (qty.isEmpty()) name else "$name（$qty）"
        out += BousaiEntry(
            id = item.optString("id").ifBlank { "b$i" },
            title = title,
            due = item.optString("due").takeIf { MemoPlanner.parseDate(it) != null },
            shift = item.optString("shift").takeIf { MemoPlanner.parseDate(it) != null },
            time = item.optString("time").takeIf { MemoPlanner.parseTime(it) != null },
        )
    }
    return out
}

private fun readCars(tabs: JSONArray?): List<CarEntry> {
    if (tabs == null) return emptyList()
    val out = ArrayList<CarEntry>()
    for (t in 0 until tabs.length()) {
        val tab = tabs.optJSONObject(t) ?: continue
        if (tab.optString("kind") != MemoPlanner.KIND_CAR) continue
        val tabId = tab.optString("id").ifBlank { "car" }
        val items = tab.optJSONArray("items") ?: continue
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            out += CarEntry(
                id = item.optString("id").ifBlank { "car$i" },
                tabId = tabId,
                title = item.optString("name").trim().ifEmpty { "車" },
                done = item.optString("done").takeIf { MemoPlanner.parseDate(it) != null },
                months = jsonWholeNumber(item, "months"),
                shift = item.optString("shift").takeIf { MemoPlanner.parseDate(it) != null },
                time = item.optString("time").takeIf { MemoPlanner.parseTime(it) != null },
            )
        }
    }
    return out
}

private fun readExtras(tabs: JSONArray?): List<ExtraEntry> {
    if (tabs == null) return emptyList()
    val out = ArrayList<ExtraEntry>()
    for (t in 0 until tabs.length()) {
        val tab = tabs.optJSONObject(t) ?: continue
        if (tab.optString("kind") == MemoPlanner.KIND_CAR) continue
        val tabId = tab.optString("id").ifBlank { "t$t" }
        val tabName = tab.optString("name").trim().ifEmpty { "タブ" }
        val items = tab.optJSONArray("items") ?: continue
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            out += ExtraEntry(
                tabId = tabId,
                tabName = tabName,
                id = item.optString("id").ifBlank { "x$i" },
                title = item.optString("name").trim().ifEmpty { tabName },
                done = item.optString("done").takeIf { MemoPlanner.parseDate(it) != null },
                months = jsonWholeNumber(item, "months"),
                shift = item.optString("shift").takeIf { MemoPlanner.parseDate(it) != null },
                time = item.optString("time").takeIf { MemoPlanner.parseTime(it) != null },
                repeat = item.optString("repeat").takeIf { it in REPEATS },
                every = jsonWholeNumber(item, "every"),
                basis = item.optString("basis").takeIf { it == MemoPlanner.BASIS_PLAN || it == MemoPlanner.BASIS_DONE },
                due = item.optString("due").takeIf { MemoPlanner.parseDate(it) != null },
                series = item.optString("series").takeIf { MemoPlanner.parseDate(it) != null },
                sound = if (item.has("sound") && item.opt("sound") is Boolean) item.getBoolean("sound") else true,
            )
        }
    }
    return out
}

private fun readLead(raw: Any?): Int? {
    val number = when (raw) {
        is Number -> raw.toInt()
        is String -> raw.toIntOrNull()
        else -> null
    } ?: return null
    return number.takeIf { it in MemoPlanner.LEAD_CHOICES }
}

data class PendingMove(
    val kind: String,
    val id: String,
    val tabId: String = "",
    val date: String,
)

data class MoveMergeResult(
    val json: String,
    val stillPending: List<PendingMove>,
)

/**
 * Keeps a widget date change until the screen stores the same date.
 * A move already visible in [json], or an item the screen has deleted, is dropped.
 */
fun mergePendingMoves(json: String, pending: List<PendingMove>): MoveMergeResult {
    if (pending.isEmpty()) return MoveMergeResult(json, emptyList())
    try {
        JSONObject(json)
    } catch (_: Exception) {
        return MoveMergeResult(json, pending)
    }
    var current = json
    val still = ArrayList<PendingMove>()
    for (move in pending) {
        if (MemoPlanner.parseDate(move.date) == null || move.id.isBlank() || move.kind.isBlank()) {
            still += move
            continue
        }
        when (moveState(current, move)) {
            MoveState.Reflected, MoveState.Missing, MoveState.Finished -> Unit
            MoveState.Open -> {
                current = moveOccurrence(current, move.kind, move.id, move.tabId, move.date)
                still += move
            }
        }
    }
    return MoveMergeResult(current, still)
}

private enum class MoveState { Reflected, Missing, Finished, Open }

private fun moveState(json: String, move: PendingMove): MoveState {
    val root = try {
        JSONObject(json)
    } catch (_: Exception) {
        return MoveState.Open
    }
    return when (move.kind) {
        MemoPlanner.KIND_MEMO -> memoMove(root.optJSONArray("memos"), move.id, move.date)
        MemoPlanner.KIND_CLEAN -> shiftMove(root.optJSONArray("cleaning"), move.id, move.date, finished = false)
        MemoPlanner.KIND_BOUSAI -> bousaiMove(root.optJSONArray("bousai"), move.id, move.date)
        else -> tabMove(root.optJSONArray("tabs"), move.id, move.tabId, move.date)
    }
}

private fun memoMove(array: JSONArray?, itemId: String, date: String): MoveState {
    if (array == null) return MoveState.Open
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id") != itemId) continue
        if (MemoPlanner.parseDate(item.optString("done")) != null) return MoveState.Finished
        return if (item.optString("due") == date) MoveState.Reflected else MoveState.Open
    }
    return MoveState.Missing
}

private fun shiftMove(array: JSONArray?, itemId: String, date: String, finished: Boolean): MoveState {
    if (array == null) return MoveState.Open
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id") != itemId) continue
        if (finished) return MoveState.Finished
        return if (item.optString("shift") == date) MoveState.Reflected else MoveState.Open
    }
    return MoveState.Missing
}

private fun bousaiMove(array: JSONArray?, itemId: String, date: String): MoveState {
    if (array == null) return MoveState.Open
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id") != itemId) continue
        val clear = MemoPlanner.parseDate(item.optString("due")) == null &&
            MemoPlanner.parseDate(item.optString("shift")) == null
        if (clear) return MoveState.Finished
        return if (item.optString("shift") == date) MoveState.Reflected else MoveState.Open
    }
    return MoveState.Missing
}

private fun tabMove(tabs: JSONArray?, itemId: String, tabId: String, date: String): MoveState {
    if (tabs == null) return MoveState.Open
    var tabFound = tabId.isBlank()
    for (t in 0 until tabs.length()) {
        val tab = tabs.optJSONObject(t) ?: continue
        if (tabId.isNotBlank() && tab.optString("id") != tabId) continue
        tabFound = true
        val items = tab.optJSONArray("items") ?: return MoveState.Open
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (item.optString("id") != itemId) continue
            return if (item.optString("shift") == date) MoveState.Reflected else MoveState.Open
        }
    }
    return if (tabFound) MoveState.Missing else MoveState.Open
}

fun moveOccurrence(json: String, kind: String, itemId: String, tabId: String, date: String): String {
    if (MemoPlanner.parseDate(date) == null || itemId.isBlank()) return json
    val root = try {
        JSONObject(json)
    } catch (_: Exception) {
        return json
    }
    when (kind) {
        MemoPlanner.KIND_MEMO -> setMemoDue(root.optJSONArray("memos"), itemId, date)
        MemoPlanner.KIND_CLEAN -> setShift(root.optJSONArray("cleaning"), itemId, date)
        MemoPlanner.KIND_BOUSAI -> setShift(root.optJSONArray("bousai"), itemId, date)
        else -> setTabShift(root.optJSONArray("tabs"), itemId, tabId, date)
    }
    return root.toString()
}

private fun setMemoDue(array: JSONArray?, itemId: String, date: String) {
    if (array == null) return
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id") != itemId) continue
        item.put("due", date)
    }
}

private fun setShift(array: JSONArray?, itemId: String, date: String) {
    if (array == null) return
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id") != itemId) continue
        item.put("shift", date)
    }
}

private fun setTabShift(tabs: JSONArray?, itemId: String, tabId: String, date: String) {
    if (tabs == null) return
    for (t in 0 until tabs.length()) {
        val tab = tabs.optJSONObject(t) ?: continue
        if (tabId.isNotBlank() && tab.optString("id") != tabId) continue
        val items = tab.optJSONArray("items") ?: continue
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (item.optString("id") != itemId) continue
            item.put("shift", date)
        }
    }
}

data class PendingCompletion(
    val kind: String,
    val id: String,
    val tabId: String = "",
    val day: String,
)

data class MergeResult(
    val json: String,
    val stillPending: List<PendingCompletion>,
)

/**
 * Keeps widget completions that the screen has not echoed yet.
 * A completion already present in [json], or an item the screen has deleted, is dropped
 * from [MergeResult.stillPending] and is not applied again.
 * Completions without a stored day are left pending and are not applied.
 */
fun mergePendingCompletions(json: String, pending: List<PendingCompletion>): MergeResult {
    if (pending.isEmpty()) return MergeResult(json, emptyList())
    try {
        JSONObject(json)
    } catch (_: Exception) {
        return MergeResult(json, pending)
    }
    var current = json
    val still = ArrayList<PendingCompletion>()
    for (item in pending) {
        if (MemoPlanner.parseDate(item.day) == null || item.id.isBlank() || item.kind.isBlank()) {
            still += item
            continue
        }
        when (completionState(current, item)) {
            CompletionState.Reflected, CompletionState.Missing -> Unit
            CompletionState.Open -> {
                current = completeOccurrence(current, item.kind, item.id, item.tabId, item.day)
                still += item
            }
            CompletionState.Unknown -> still += item
        }
    }
    return MergeResult(current, still)
}

private enum class CompletionState { Reflected, Missing, Open, Unknown }

private fun completionState(json: String, item: PendingCompletion): CompletionState {
    val root = try {
        JSONObject(json)
    } catch (_: Exception) {
        return CompletionState.Unknown
    }
    return when (item.kind) {
        MemoPlanner.KIND_MEMO -> memoCompletion(root.optJSONArray("memos"), item.id)
        MemoPlanner.KIND_CLEAN -> cleanCompletion(root.optJSONArray("cleaning"), item.id, item.day)
        MemoPlanner.KIND_BOUSAI -> bousaiCompletion(root.optJSONArray("bousai"), item.id)
        else -> tabCompletion(root.optJSONArray("tabs"), item.id, item.tabId, item.day)
    }
}

private fun memoCompletion(array: JSONArray?, itemId: String): CompletionState {
    if (array == null) return CompletionState.Unknown
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id") != itemId) continue
        return if (MemoPlanner.parseDate(item.optString("done")) != null) {
            CompletionState.Reflected
        } else {
            CompletionState.Open
        }
    }
    return CompletionState.Missing
}

private fun cleanCompletion(array: JSONArray?, itemId: String, day: String): CompletionState {
    if (array == null) return CompletionState.Unknown
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id") != itemId) continue
        val done = item.optString("done") == day
        return if (done && MemoPlanner.parseDate(item.optString("shift")) == null) {
            CompletionState.Reflected
        } else {
            CompletionState.Open
        }
    }
    return CompletionState.Missing
}

private fun bousaiCompletion(array: JSONArray?, itemId: String): CompletionState {
    if (array == null) return CompletionState.Unknown
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id") != itemId) continue
        val clear = MemoPlanner.parseDate(item.optString("due")) == null &&
            MemoPlanner.parseDate(item.optString("shift")) == null
        return if (clear) CompletionState.Reflected else CompletionState.Open
    }
    return CompletionState.Missing
}

private fun tabCompletion(tabs: JSONArray?, itemId: String, tabId: String, day: String): CompletionState {
    if (tabs == null) return CompletionState.Unknown
    var tabFound = tabId.isBlank()
    for (t in 0 until tabs.length()) {
        val tab = tabs.optJSONObject(t) ?: continue
        if (tabId.isNotBlank() && tab.optString("id") != tabId) continue
        tabFound = true
        val items = tab.optJSONArray("items") ?: return CompletionState.Unknown
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (item.optString("id") != itemId) continue
            val done = item.optString("done") == day && MemoPlanner.parseDate(item.optString("shift")) == null
            return if (done) CompletionState.Reflected else CompletionState.Open
        }
    }
    return if (tabFound) CompletionState.Missing else CompletionState.Unknown
}

fun completeOccurrence(json: String, kind: String, itemId: String, tabId: String, today: String): String {
    if (MemoPlanner.parseDate(today) == null || itemId.isBlank()) return json
    val root = try {
        JSONObject(json)
    } catch (_: Exception) {
        return json
    }
    HistoryLog.record(root, kind, itemId, tabId, today)
    when (kind) {
        MemoPlanner.KIND_MEMO -> markMemoDone(root.optJSONArray("memos"), itemId, today)
        MemoPlanner.KIND_CLEAN -> markChoreDone(root.optJSONArray("cleaning"), itemId, today)
        MemoPlanner.KIND_BOUSAI -> clearBousai(root.optJSONArray("bousai"), itemId)
        else -> markTabDone(root.optJSONArray("tabs"), itemId, tabId, today)
    }
    return root.toString()
}

private fun markMemoDone(array: JSONArray?, itemId: String, today: String) {
    if (array == null) return
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id") != itemId) continue
        if (MemoPlanner.parseDate(item.optString("done")) == null) item.put("done", today)
    }
}

private fun markChoreDone(array: JSONArray?, itemId: String, today: String) {
    if (array == null) return
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id") != itemId) continue
        item.put("done", today)
        item.put("shift", JSONObject.NULL)
    }
}

private fun clearBousai(array: JSONArray?, itemId: String) {
    if (array == null) return
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        if (item.optString("id") != itemId) continue
        item.put("due", JSONObject.NULL)
        item.put("shift", JSONObject.NULL)
    }
}

private fun markTabDone(tabs: JSONArray?, itemId: String, tabId: String, today: String) {
    if (tabs == null) return
    for (t in 0 until tabs.length()) {
        val tab = tabs.optJSONObject(t) ?: continue
        if (tabId.isNotBlank() && tab.optString("id") != tabId) continue
        val items = tab.optJSONArray("items") ?: continue
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            if (item.optString("id") != itemId) continue
            item.put("done", today)
            item.put("shift", JSONObject.NULL)
            val repeat = item.optString("repeat")
            if (repeat in REPEATS) {
                val every = jsonWholeNumber(item, "every") ?: jsonWholeNumber(item, "months") ?: 1
                val basis = item.optString("basis").ifBlank { MemoPlanner.BASIS_PLAN }
                val planned = MemoPlanner.parseDate(item.optString("due"))
                    ?: MemoPlanner.parseDate(item.optString("series"))
                val series = MemoPlanner.parseDate(item.optString("series")) ?: planned
                val todayDate = MemoPlanner.parseDate(today) ?: continue
                val advanced = MemoPlanner.advanceDaily(planned, series, repeat, every, basis, todayDate)
                item.put("due", advanced.due.toString())
                item.put("series", advanced.series.toString())
            }
        }
    }
}

private fun readRings(obj: JSONObject?): Map<String, Boolean> {
    if (obj == null) return emptyMap()
    val out = LinkedHashMap<String, Boolean>()
    val keys = obj.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        if (obj.opt(key) is Boolean) out[key] = obj.getBoolean(key)
    }
    return out
}

private fun jsonWholeNumber(obj: JSONObject, key: String): Int? {
    if (!obj.has(key) || obj.isNull(key)) return null
    val value = obj.get(key)
    if (value !is Number) return null
    val asDouble = value.toDouble()
    if (!asDouble.isFinite() || asDouble % 1.0 != 0.0) return null
    val asLong = asDouble.toLong()
    if (asLong !in Int.MIN_VALUE..Int.MAX_VALUE) return null
    return asLong.toInt()
}

private fun readMemos(array: JSONArray): List<MemoEntry> {
    val out = ArrayList<MemoEntry>(array.length())
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val text = item.optString("text").trim()
        if (text.isEmpty()) continue
        val due = item.optString("due").takeIf { MemoPlanner.parseDate(it) != null }
        val time = item.optString("time").takeIf { MemoPlanner.parseTime(it) != null }
        val done = item.optString("done").let { MemoPlanner.parseDate(it) != null }
        val id = item.optString("id").ifBlank { "m$i" }
        val leadAlarm = item.has("leadAlarm") && item.opt("leadAlarm") is Boolean && item.getBoolean("leadAlarm")
        out += MemoEntry(
            id = id,
            text = text,
            due = due,
            time = time,
            done = done,
            lead = readLead(item.opt("lead")),
            leadAlarm = leadAlarm,
        )
    }
    return out
}

fun plannedMemosToJson(items: List<PlannedMemoAlarm>): String {
    val array = JSONArray()
    for (item in items) {
        array.put(
            JSONObject()
                .put("id", item.id)
                .put("at", Instant.ofEpochMilli(item.triggerAtMillis).atZone(MemoPlanner.ZONE).toOffsetDateTime().toString())
                .put("date", item.date)
                .put("time", item.time)
                .put("title", item.title)
                .put("detail", item.detail),
        )
    }
    return JSONObject().put("items", array).toString()
}
