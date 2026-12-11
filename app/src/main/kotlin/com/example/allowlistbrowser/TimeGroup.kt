package com.example.allowlistbrowser

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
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
        days.isEmpty() -> "Choose at least one day."
        start == stop -> "Choose different start and stop times."
        start.second != 0 || start.nano != 0 || stop.second != 0 || stop.nano != 0 -> "Use hours and minutes."
        else -> null
    }

    fun label(locale: Locale, is24Hour: Boolean): String {
        val daysLabel = when (days) {
            DayOfWeek.values().toSet() -> "Every day"
            weekdays -> "Weekdays"
            else -> days.sorted().joinToString(", ") { it.getDisplayName(java.time.format.TextStyle.SHORT, locale) }
        }
        return "$daysLabel · ${format(start, locale, is24Hour)}–${format(stop, locale, is24Hour)}" +
            if (stop < start) " (next day)" else ""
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

data class TimeGroup(val name: String, val windows: List<TimeWindow>) {
    internal val weekMinutes by lazy { windows.flatMap { it.weekMinutes() }.filterNot { it.isEmpty() } }

    fun isOpen(now: LocalDateTime): Boolean {
        val minute = now.weekMinute()
        return weekMinutes.any { minute in it }
    }

    fun problem(): String? {
        if (name.isBlank() || name != name.trim() || name.length > 80 || name.any { it.isISOControl() || it == '\u2028' || it == '\u2029' }) {
            return "Enter a group name of 1 to 80 characters on one line."
        }
        if (windows.isEmpty()) return "Add at least one time window."
        return windows.firstNotNullOfOrNull { it.problem() }
    }
}

internal fun LocalDateTime.weekMinute(): Int = (dayOfWeek.value - 1) * MINUTES_PER_DAY + toLocalTime().minuteOfDay()
