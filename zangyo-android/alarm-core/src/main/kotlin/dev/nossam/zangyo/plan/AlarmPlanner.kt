package dev.nossam.zangyo.plan

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min
import kotlin.math.round
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException

/**
 * Decides which alarms ring for the 就業 calendar.
 *
 * A day shift with the early flag uses the early set; night uses the night set.
 * 休み (off) and 年休 (leave) use their own sets, which start empty.
 * A per-day override replaces that day's usual times, or silences the day.
 * Every time is on the same calendar day, in Asia/Tokyo.
 */
object AlarmPlanner {
    val ZONE: ZoneId = ZoneId.of("Asia/Tokyo")
    const val DEFAULT_HORIZON_DAYS = 21
    const val SNOOZE_MINUTES = 5
    const val TIME_PASSED = "その時刻はもう過ぎています"
    const val TIME_GONE = "このアラームはもうありません"

    val KIND_LABELS = linkedMapOf(
        "early" to "早出の昼勤",
        "day" to "通常の昼勤",
        "night" to "夜勤",
        "off" to "休み",
        "leave" to "年休",
        "override" to "この日だけ",
    )

    fun defaultAlarms(): Map<String, List<AlarmRow>> = mapOf(
        "early" to listOf(
            AlarmRow("目覚まし", "02:00"),
            AlarmRow("出勤", "04:20"),
            AlarmRow("移動", "05:55"),
            AlarmRow("休憩", "11:18"),
        ),
        "day" to listOf(
            AlarmRow("目覚まし", "02:15"),
            AlarmRow("出勤", "04:35"),
            AlarmRow("移動", "06:07"),
            AlarmRow("休憩", "11:18"),
        ),
        "night" to listOf(
            AlarmRow("目覚まし", "14:30"),
            AlarmRow("移動", "16:47"),
            AlarmRow("休憩", "21:59"),
        ),
        "off" to emptyList(),
        "leave" to emptyList(),
    )

    fun alarmKind(data: WorkData, iso: String): String? {
        val override = data.dayAlarms[iso]
        if (override != null) {
            if (override.mute) return null
            if (override.times.isNotEmpty()) return "override"
        }
        if (iso in data.leave) return "leave"
        return when (data.shifts[iso]) {
            "night" -> "night"
            "day" -> if (isEarly(data, iso)) "early" else "day"
            "off" -> "off"
            else -> null
        }
    }

    /** 1 is Monday … 7 is Sunday, matching the 「月〜日」 picker. */
    fun isEarly(data: WorkData, iso: String): Boolean {
        if (data.shifts[iso] != "day") return false
        if (iso in data.earlySkip) return false
        if (iso in data.early) return true
        val date = try {
            LocalDate.parse(iso)
        } catch (_: DateTimeParseException) {
            return false
        }
        return date.dayOfWeek.value in data.earlyWeekdays
    }

    fun snoozeTrigger(nowMillis: Long, minutes: Int = SNOOZE_MINUTES): Long =
        nowMillis + minutes * 60_000L

    fun plan(
        data: WorkData,
        now: ZonedDateTime,
        horizonDays: Int = DEFAULT_HORIZON_DAYS,
    ): List<PlannedAlarm> {
        require(horizonDays >= 1) { "horizonDays must be at least 1" }
        val nowZ = now.withZoneSameInstant(ZONE)
        val nowInstant = nowZ.toInstant()
        val start = nowZ.toLocalDate()
        val end = start.plusDays(horizonDays.toLong() - 1)
        val out = ArrayList<PlannedAlarm>()

        var date = start
        while (!date.isAfter(end)) {
            val iso = date.toString()
            val kind = alarmKind(data, iso)
            if (kind != null) {
                val rows = if (kind == "override") data.dayAlarms[iso]?.times.orEmpty() else data.alarms[kind].orEmpty()
                rows.forEachIndexed { index, row ->
                    if (!row.enabled) return@forEachIndexed
                    val time = parseTime(row.time) ?: return@forEachIndexed
                    val whenAt = date.atTime(time).atZone(ZONE)
                    if (!whenAt.toInstant().isAfter(nowInstant)) return@forEachIndexed
                    val title = row.label.trim().ifEmpty { "アラーム" }
                    out += PlannedAlarm(
                        id = "s|$iso|$kind|$index|${row.time}|$title",
                        triggerAtMillis = whenAt.toInstant().toEpochMilli(),
                        date = iso,
                        time = row.time,
                        title = title,
                        detail = "${formatJapaneseDate(date)} ${KIND_LABELS[kind] ?: kind}",
                        source = kind,
                    )
                }
            }
            date = date.plusDays(1)
        }

        return out.sortedWith(compareBy({ it.triggerAtMillis }, { it.id }))
    }

    /** Drop skips whose alarm is gone, or whose day is no longer that shift type. */
    fun reconcileSkips(data: WorkData, planned: List<PlannedAlarm>, skips: Set<String>): Set<String> {
        val live = planned.associateBy { it.id }
        return skips.filter { id ->
            val alarm = live[id] ?: return@filter false
            alarmKind(data, alarm.date) == alarm.source
        }.toSet()
    }

    fun skipAlarm(skips: Set<String>, id: String): Set<String> = skips + id

    fun restoreAlarm(skips: Set<String>, id: String): Set<String> = skips - id

    fun alarmsToSchedule(planned: List<PlannedAlarm>, skips: Set<String>): List<PlannedAlarm> =
        planned.filter { it.id !in skips }

    /**
     * Days entered in one calendar year, January through December.
     * 早出の昼勤 is still a day shift. 出勤 is day plus night.
     * A blank day is not counted.
     * A 年休 day is counted only as 年休, not also as 昼勤, 夜勤, or 休日.
     */
    fun countYear(data: WorkData, year: Int): YearShiftCounts {
        if (year !in 1..9999) return YearShiftCounts(0, 0, 0, 0)
        val prefix = "%04d-".format(year)
        val leaveDays = data.leave.filter { it.startsWith(prefix) && isIsoDate(it) }.toSet()
        var day = 0
        var night = 0
        var off = 0
        for ((iso, shift) in data.shifts) {
            if (!iso.startsWith(prefix) || !isIsoDate(iso) || iso in leaveDays) continue
            when (shift) {
                "day" -> day += 1
                "night" -> night += 1
                "off" -> off += 1
            }
        }
        val leave = leaveDays.size
        var earlyDays = 0
        var earlyHours = 0.0
        for ((iso, _) in data.shifts) {
            if (!iso.startsWith(prefix) || !isIsoDate(iso) || !isEarly(data, iso)) continue
            earlyDays += 1
            earlyHours += earlyHours(data, iso)
        }
        return YearShiftCounts(day, night, off, leave, earlyDays, roundHours(earlyHours))
    }

    /** Hours for one early day. A per-day value wins over the weekday setting. Not early means 0. */
    fun earlyHours(data: WorkData, iso: String): Double {
        if (!isEarly(data, iso)) return 0.0
        data.earlyHoursDay[iso]?.let { return it }
        val date = try {
            LocalDate.parse(iso)
        } catch (_: DateTimeParseException) {
            return 0.0
        }
        return data.earlyHoursWeekday[date.dayOfWeek.value] ?: 0.0
    }

    fun roundHours(value: Double): Double {
        if (!value.isFinite() || value < 0.0) return 0.0
        return round(value * 100.0) / 100.0
    }

    /** The soonest alarm that has not rung yet. Skipped ones are already absent from [alarms]. */
    fun nextUpcoming(alarms: List<PlannedAlarm>, nowMillis: Long): PlannedAlarm? {
        return alarms
            .filter { it.triggerAtMillis > nowMillis }
            .minWithOrNull(compareBy({ it.triggerAtMillis }, { it.id }))
    }

    /** 「11/5(木) 5:30 起床」 */
    fun nextAlarmText(alarm: PlannedAlarm): String {
        val date = LocalDate.parse(alarm.date)
        val dow = listOf("月", "火", "水", "木", "金", "土", "日")[date.dayOfWeek.value - 1]
        return "${date.monthValue}/${date.dayOfMonth}($dow) ${displayTime(alarm.time)} ${alarm.title}"
    }

    fun nextAlarmNotice(alarm: PlannedAlarm): String = "次のアラーム ${nextAlarmText(alarm)}"

    /** 「次の5:30を鳴らさない」 */
    fun skipActionLabel(time: String): String = "次の${displayTime(time)}を鳴らさない"

    /**
     * The day kept for entering 終了 (残業). A missing day falls back to [today].
     * A remembered day stays, including the next work day after today's overtime.
     */
    fun entryFocus(remembered: String?, today: String): String {
        if (remembered == null || !isIsoDate(remembered)) return today
        return remembered
    }

    /** 早出・残業・休日の時間。入っていない欄は null。 */
    data class DayHours(
        val early: Double? = null,
        val over: Double? = null,
        val holiday: Double? = null,
    )

    /**
     * Whether closing the day sheet should move to the next work day.
     * [force] is the save button: any entered 早出, 残業, or 休日 advances.
     * Otherwise one of those three must have been entered or changed, and one must still hold a number.
     */
    fun closeAdvances(force: Boolean, before: DayHours = DayHours(), after: DayHours = DayHours()): Boolean {
        fun finite(value: Double?) = value != null && value.isFinite()
        val now = listOf(after.early, after.over, after.holiday)
        if (now.none(::finite)) return false
        if (force) return true
        val was = listOf(before.early, before.over, before.holiday)
        return now.indices.any { index ->
            val left = was[index]
            val right = now[index]
            finite(left) != finite(right) || (finite(right) && left != right)
        }
    }

    /**
     * The next day after [from] that is a day or night shift.
     * 休日, 年休, and days with no shift are skipped. Looks up to [limit] days ahead.
     */
    fun nextWorkDay(
        from: String,
        shifts: Map<String, String>,
        leave: Set<String>,
        limit: Int = 62,
    ): String? {
        if (!isIsoDate(from) || limit < 1) return null
        var date = LocalDate.parse(from).plusDays(1)
        repeat(limit) {
            val iso = date.toString()
            val shift = shifts[iso]
            if (iso !in leave && (shift == "day" || shift == "night")) return iso
            date = date.plusDays(1)
        }
        return null
    }

    /**
     * Move one upcoming occurrence to [newTime] on its own day.
     * The day's usual times become that date's 「この日だけのアラーム」.
     * The kind's saved alarm list is left as it is.
     * A time that is not still ahead is refused and nothing is copied.
     */
    fun moveNextOccurrence(data: WorkData, alarm: PlannedAlarm, newTime: String, now: ZonedDateTime): TimeChange {
        if (!alarm.id.startsWith("s|")) return TimeChange.Rejected(TIME_GONE)
        val parsed = parseTime(newTime) ?: return TimeChange.Rejected(TIME_GONE)
        val time = "%02d:%02d".format(parsed.hour, parsed.minute)
        val date = try {
            LocalDate.parse(alarm.date)
        } catch (_: DateTimeParseException) {
            return TimeChange.Rejected(TIME_GONE)
        }
        val whenAt = date.atTime(parsed).atZone(ZONE)
        if (!whenAt.toInstant().isAfter(now.withZoneSameInstant(ZONE).toInstant())) {
            return TimeChange.Rejected(TIME_PASSED)
        }
        val parts = alarm.id.split("|", limit = 6)
        if (parts.size < 6 || parts[1] != alarm.date) return TimeChange.Rejected(TIME_GONE)
        val index = parts[3].toIntOrNull() ?: return TimeChange.Rejected(TIME_GONE)
        val rows = rowsForOccurrence(data, alarm)
        if (index !in rows.indices || rows[index].time != alarm.time) return TimeChange.Rejected(TIME_GONE)
        val updated = rows.toMutableList()
        updated[index] = rows[index].copy(time = time)
        val dayAlarms = data.dayAlarms.toMutableMap()
        dayAlarms[alarm.date] = DayOverride(mute = false, times = updated)
        return TimeChange.Updated(data.copy(dayAlarms = dayAlarms))
    }

    /** Point skips for this day at the override ids. The moved row's old id no longer matches. */
    fun retargetDaySkips(skips: Set<String>, date: String, fromKind: String): Set<String> {
        if (fromKind == "override") return skips
        return skips.map { id ->
            val parts = id.split("|", limit = 6)
            if (parts.size >= 6 && parts[0] == "s" && parts[1] == date && parts[2] == fromKind) {
                "s|$date|override|${parts[3]}|${parts[4]}|${parts[5]}"
            } else {
                id
            }
        }.toSet()
    }

    fun dayAlarmsJson(dayAlarms: Map<String, DayOverride>): String {
        val obj = JSONObject()
        for (iso in dayAlarms.keys.sorted()) {
            val override = dayAlarms.getValue(iso)
            val item = JSONObject()
            if (override.mute) {
                item.put("mute", true)
                item.put("times", JSONArray())
            } else {
                val times = JSONArray()
                for (row in override.times) {
                    times.put(
                        JSONObject()
                            .put("label", row.label)
                            .put("time", row.time)
                            .put("enabled", row.enabled),
                    )
                }
                item.put("mute", false)
                item.put("times", times)
            }
            obj.put(iso, item)
        }
        return obj.toString()
    }

    /** Replace only dayAlarms. Every other saved field stays in the JSON. */
    fun replaceDayAlarms(json: String, dayAlarms: Map<String, DayOverride>): String {
        val root = if (json.isBlank()) JSONObject() else JSONObject(json)
        root.put("dayAlarms", JSONObject(dayAlarmsJson(dayAlarms)))
        return root.toString()
    }

    fun sameDayAlarms(stateJson: String, pendingJson: String): Boolean {
        val pending = try {
            parseWorkData(JSONObject().put("dayAlarms", JSONObject(pendingJson)).toString()).dayAlarms
        } catch (_: Exception) {
            return false
        }
        val state = try {
            parseWorkData(stateJson).dayAlarms
        } catch (_: Exception) {
            return false
        }
        return state == pending
    }

    private fun rowsForOccurrence(data: WorkData, alarm: PlannedAlarm): List<AlarmRow> {
        val existing = data.dayAlarms[alarm.date]
        if (existing != null && !existing.mute && existing.times.isNotEmpty()) return existing.times
        if (alarm.source == "override") return existing?.times.orEmpty()
        return data.alarms[alarm.source].orEmpty()
    }

    fun displayTime(hhmm: String): String {
        val parsed = parseTime(hhmm) ?: return hhmm
        return "${parsed.hour}:${parsed.minute.toString().padStart(2, '0')}"
    }

    fun formatJapaneseDate(date: LocalDate): String {
        val dow = listOf("月", "火", "水", "木", "金", "土", "日")[date.dayOfWeek.value - 1]
        return "${date.monthValue}月${date.dayOfMonth}日（$dow）"
    }

    fun parseTime(text: String): LocalTime? {
        if (!TIME.matches(text)) return null
        val hour = text.substring(0, 2).toInt()
        val minute = text.substring(3, 5).toInt()
        if (hour !in 0..23 || minute !in 0..59) return null
        return LocalTime.of(hour, minute)
    }
}

data class YearShiftCounts(
    val day: Int,
    val night: Int,
    val off: Int,
    val leave: Int,
    val earlyDays: Int = 0,
    val earlyHours: Double = 0.0,
) {
    /** 出勤: day shifts plus night shifts. Early days are already inside [day]. */
    val attended: Int get() = day + night
}

sealed class TimeChange {
    data class Updated(val data: WorkData) : TimeChange()
    data class Rejected(val message: String) : TimeChange()
}

data class AlarmRow(val label: String, val time: String, val enabled: Boolean = true)

data class DayOverride(val mute: Boolean, val times: List<AlarmRow> = emptyList())

data class WorkData(
    val shifts: Map<String, String>,
    val early: Set<String>,
    val leave: Set<String>,
    val alarms: Map<String, List<AlarmRow>>,
    val dayAlarms: Map<String, DayOverride> = emptyMap(),
    val earlyWeekdays: Set<Int> = emptySet(),
    val earlySkip: Set<String> = emptySet(),
    val earlyHoursWeekday: Map<Int, Double> = emptyMap(),
    val earlyHoursDay: Map<String, Double> = emptyMap(),
)

data class PlannedAlarm(
    val id: String,
    val triggerAtMillis: Long,
    val date: String,
    val time: String,
    val title: String,
    val detail: String,
    val source: String,
)

private val ISO_DATE = Regex("""^\d{4}-\d{2}-\d{2}$""")
private val TIME = Regex("""^\d{2}:\d{2}$""")

fun parseWorkData(json: String): WorkData {
    val root = JSONObject(json)
    val shifts = linkedMapOf<String, String>()
    val shiftObj = root.optJSONObject("shifts")
    if (shiftObj != null) {
        val keys = shiftObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!isIsoDate(key)) continue
            when (val value = shiftObj.optString(key)) {
                "day", "night", "off" -> shifts[key] = value
            }
        }
    }
    return WorkData(
        shifts = shifts,
        early = readDates(root.opt("early")),
        leave = readDates(root.opt("leave")),
        alarms = readAlarms(root.opt("alarms")),
        dayAlarms = readDayAlarms(root.optJSONObject("dayAlarms")),
        earlyWeekdays = readWeekdays(root.opt("earlyWeekdays")),
        earlySkip = readDates(root.opt("earlySkip")),
        earlyHoursWeekday = readWeekdayHours(root.optJSONObject("earlyHoursWeekday")),
        earlyHoursDay = readDayHours(root.optJSONObject("earlyHoursDay")),
    )
}

private fun readAlarms(raw: Any?): Map<String, List<AlarmRow>> {
    val defaults = AlarmPlanner.defaultAlarms()
    if (raw !is JSONObject) return defaults
    return AlarmPlanner.defaultAlarms().keys.associateWith { kind ->
        val value = raw.opt(kind)
        if (value is JSONArray) parseRows(value) else defaults.getValue(kind)
    }
}

private fun parseRows(array: JSONArray): List<AlarmRow> {
    val rows = ArrayList<AlarmRow>(array.length())
    for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val time = item.optString("time")
        val enabled = if (item.has("enabled") && item.opt("enabled") is Boolean) item.getBoolean("enabled") else true
        rows += AlarmRow(
            label = item.optString("label"),
            time = if (TIME.matches(time)) time else "",
            enabled = enabled,
        )
    }
    return rows
}

private fun readDayAlarms(raw: JSONObject?): Map<String, DayOverride> {
    if (raw == null) return emptyMap()
    val out = linkedMapOf<String, DayOverride>()
    val keys = raw.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        if (!isIsoDate(key)) continue
        val item = raw.optJSONObject(key) ?: continue
        if (item.optBoolean("mute", false)) {
            out[key] = DayOverride(mute = true)
            continue
        }
        val times = item.optJSONArray("times")?.let { parseRows(it) }.orEmpty()
        if (times.isNotEmpty()) out[key] = DayOverride(mute = false, times = times)
    }
    return out
}

private fun readWeekdayHours(raw: JSONObject?): Map<Int, Double> {
    if (raw == null) return emptyMap()
    val out = linkedMapOf<Int, Double>()
    val keys = raw.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        val dow = key.toIntOrNull() ?: continue
        if (dow !in 1..7) continue
        val hours = readHour(raw.opt(key)) ?: continue
        if (hours > 0.0) out[dow] = hours
    }
    return out
}

private fun readDayHours(raw: JSONObject?): Map<String, Double> {
    if (raw == null) return emptyMap()
    val out = linkedMapOf<String, Double>()
    val keys = raw.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        if (!isIsoDate(key)) continue
        val hours = readHour(raw.opt(key)) ?: continue
        out[key] = hours
    }
    return out
}

private fun readHour(raw: Any?): Double? {
    val number = when (raw) {
        is Number -> raw.toDouble()
        is String -> raw.toString().trim().toDoubleOrNull()
        else -> null
    } ?: return null
    if (!number.isFinite() || number < 0.0) return null
    return AlarmPlanner.roundHours(min(number, 24.0))
}

private fun readWeekdays(raw: Any?): Set<Int> {
    if (raw !is JSONArray) return emptySet()
    return (0 until raw.length()).mapNotNull { index ->
        val value = raw.opt(index)
        val number = (value as? Number)?.toInt() ?: return@mapNotNull null
        number.takeIf { it in 1..7 }
    }.toSet()
}

private fun readDates(raw: Any?): Set<String> {
    val values = when (raw) {
        is JSONArray -> (0 until raw.length()).map { raw.optString(it) }
        is String -> raw.split('.')
        else -> emptyList()
    }
    return values.filter(::isIsoDate).toSet()
}

private fun isIsoDate(text: String): Boolean {
    if (!ISO_DATE.matches(text)) return false
    return try {
        LocalDate.parse(text)
        true
    } catch (_: DateTimeParseException) {
        false
    }
}

fun plannedToJson(items: List<PlannedAlarm>, horizonDays: Int, skipped: Set<String> = emptySet()): String {
    val array = JSONArray()
    for (item in items) {
        array.put(
            JSONObject()
                .put("id", item.id)
                .put("at", Instant.ofEpochMilli(item.triggerAtMillis).atZone(AlarmPlanner.ZONE).toOffsetDateTime().toString())
                .put("date", item.date)
                .put("time", item.time)
                .put("title", item.title)
                .put("detail", item.detail)
                .put("source", item.source)
                .put("skipped", item.id in skipped),
        )
    }
    return JSONObject()
        .put("horizonDays", horizonDays)
        .put("items", array)
        .toString()
}
