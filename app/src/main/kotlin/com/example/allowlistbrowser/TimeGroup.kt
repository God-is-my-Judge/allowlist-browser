package com.example.allowlistbrowser

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val MINUTES_PER_DAY = 24 * 60
internal const val MINUTES_PER_WEEK = 7 * MINUTES_PER_DAY
private fun LocalTime.minuteOfDay() = hour * 60 + minute

data class TimeWindow(val days: Set<DayOfWeek>, val start: LocalTime, val stop: LocalTime) {
    /** Monday at midnight is minute zero. Split a Sunday overnight window at the week boundary. */
    internal fun weekMinutes(): List<IntRange> = days.flatMap { day ->
        val offset = (day.value - 1) * MINUTES_PER_DAY
        val first = offset + start.minuteOfDay()
        val stopMinute = offset + stop.minuteOfDay() + if (stop < start) MINUTES_PER_DAY else 0
        if (stopMinute <= MINUTES_PER_WEEK) listOf(first until stopMinute)
        else listOf(first until MINUTES_PER_WEEK, 0 until (stopMinute - MINUTES_PER_WEEK))
    }

    fun problem(): String? = when {
        days.isEmpty() -> tr("Choose at least one day.")
        start == stop -> tr("Choose different start and stop times.")
        start.second != 0 || start.nano != 0 || stop.second != 0 || stop.nano != 0 -> tr("Use hours and minutes.")
        else -> null
    }

    fun label(locale: Locale, is24Hour: Boolean): String {
        val daysLabel = when (days) {
            DayOfWeek.values().toSet() -> tr("Every day")
            weekdays -> tr("Weekdays")
            else -> days.sorted().joinToString(", ") { it.getDisplayName(java.time.format.TextStyle.SHORT, locale) }
        }
        return "$daysLabel · ${format(start, locale, is24Hour)}–${format(stop, locale, is24Hour)}" +
            if (stop < start) tr(" (next day)") else ""
    }

    fun encode(): String = "${days.sorted().joinToString(",") { it.value.toString() }}\t$start\t$stop"

    companion object {
        val weekdays = DayOfWeek.values().take(5).toSet()

        fun format(time: LocalTime, locale: Locale, is24Hour: Boolean): String =
            time.format(DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a", locale))

        fun decode(text: String): TimeWindow? {
            val fields = text.split('\t')
            if (fields.size != 3) return null
            val days = fields[0].split(',').map { token ->
                val day = token.toIntOrNull() ?: return null
                DayOfWeek.values().getOrNull(day - 1) ?: return null
            }.toSet()
            val start = parseTime(fields[1]) ?: return null
            val stop = parseTime(fields[2]) ?: return null
            return TimeWindow(days, start, stop).takeIf { it.problem() == null }
        }

        private fun parseTime(value: String): LocalTime? = try {
            LocalTime.parse(value).takeIf { it.toString() == value }
        } catch (_: java.time.format.DateTimeParseException) {
            null
        }
    }
}

/** An explicit pause with no end time lasts until the trusted partner resumes this group. */
data class GroupPause(val until: Instant?) {
    fun activeAt(at: Instant) = until == null || at < until
}

data class TimeGroup(
    val name: String, val windows: List<TimeWindow>, val limit: DailyLimit? = null, val pause: GroupPause? = null,
) {
    // Switching a limit off keeps the group's membership and fields for later.
    val activeLimit get() = limit?.takeIf { it.enabled }
    internal val weekMinutes by lazy { windows.flatMap { it.weekMinutes() }.filterNot { it.isEmpty() } }

    fun isOpen(now: LocalDateTime): Boolean {
        if (windows.isEmpty()) return limit != null
        val minute = now.weekMinute()
        return weekMinutes.any { minute in it }
    }

    // Only access grants can be paused. Timed blocks always use the saved weekly hours.
    fun pausedAt(now: ZonedDateTime) = pause?.activeAt(now.toInstant()) == true
    fun grantsAccess(now: ZonedDateTime) = !pausedAt(now) && isOpen(now.toLocalDateTime())

    /** A continuous or minutes-only group has no closing boundary. Offer the next local midnight. */
    fun pauseEnd(now: ZonedDateTime): ZonedDateTime? = if (!grantsAccess(now)) null
        else nextOpening(now) ?: now.toLocalDate().plusDays(1).atStartOfDay(now.zone)

    /** Adjacent and overlapping windows count as a single stretch of access. */
    fun nextOpening(after: ZonedDateTime): ZonedDateTime? =
        scheduleBoundaries(listOf(this), after).firstOrNull {
            isOpen(it.toLocalDateTime()) && !isOpen(it.minusNanos(1).toLocalDateTime())
        }

    fun problem(): String? {
        if (name.isBlank() || name != name.trim() || name.length > 80 || name.any { it.isISOControl() || it == '\u2028' || it == '\u2029' }) {
            return tr("Enter a group name of 1 to 80 characters on one line.")
        }
        if (windows.isEmpty() && limit == null) return tr("Add a time window or set a daily limit.")
        limit?.problem()?.let { return it }
        return windows.firstNotNullOfOrNull { it.problem() }
    }
}

internal fun LocalDateTime.weekMinute(): Int = (dayOfWeek.value - 1) * MINUTES_PER_DAY + toLocalTime().minuteOfDay()

/** Real instants at which weekly hours can change. Two weeks covers a window lost to a clock jump. */
internal fun scheduleBoundaries(groups: List<TimeGroup>, after: ZonedDateTime): List<ZonedDateTime> {
    if (groups.isEmpty()) return emptyList()
    val monday = after.toLocalDate().minusDays(after.dayOfWeek.value - 1L).atStartOfDay()
    val end = after.plusWeeks(2)
    val candidates = sortedSetOf<Instant>()
    val minutes = groups.flatMap { it.weekMinutes }.flatMap { listOf(it.first, it.last + 1) }.distinct()
    val rules = after.zone.rules
    for (week in 0L..2L) {
        for (minute in minutes) {
            val wall = monday.plusWeeks(week).plusMinutes(minute.toLong())
            // A repeated wall time occurs at both offsets. A skipped time never occurs.
            for (offset in rules.getValidOffsets(wall)) candidates.add(wall.toInstant(offset))
        }
    }
    // A clock jump itself can enter or leave a window, even between two named boundaries.
    var transition = rules.nextTransition(after.toInstant())
    while (transition != null && transition.instant <= end.toInstant()) {
        candidates.add(transition.instant)
        transition = rules.nextTransition(transition.instant)
    }
    return candidates.filter { it > after.toInstant() && it <= end.toInstant() }.map { it.atZone(after.zone) }
}
