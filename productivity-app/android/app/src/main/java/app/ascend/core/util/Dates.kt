package app.ascend.core.util

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

object Dates {
    fun today(): LocalDate = LocalDate.now()
    fun iso(date: LocalDate): String = date.toString()
    fun parse(date: String): LocalDate = LocalDate.parse(date)
    fun friendly(date: LocalDate, today: LocalDate = today()): String = when (date) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))
    }
    /** "Mon, Dec 14": the overline on Home and Planner. */
    fun brief(date: LocalDate): String = date.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault()))
    fun long(date: LocalDate): String = date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))
    fun dayShort(isoDay: Int): String = DayOfWeek.of(isoDay).getDisplayName(TextStyle.SHORT, Locale.getDefault())
    fun dayNarrow(isoDay: Int): String = DayOfWeek.of(isoDay).getDisplayName(TextStyle.NARROW, Locale.getDefault())
    fun clock(time: String): String = runCatching {
        LocalTime.parse(time).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    }.getOrDefault(time)
    fun days(days: List<Int>): String = when {
        days.size == 7 -> "Every day"
        days == listOf(1, 2, 3, 4, 5) -> "Weekdays"
        days == listOf(6, 7) -> "Weekends"
        else -> days.joinToString(", ") { dayShort(it) }
    }
}

fun minutesLabel(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}

/** "1h 15m": for stat tiles where space is tight. */
fun shortMinutes(minutes: Int): String = when {
    minutes < 60 -> "${minutes}m"
    minutes % 60 == 0 -> "${minutes / 60}h"
    else -> "${minutes / 60}h ${minutes % 60}m"
}

fun percent(value: Double?): String = value?.let { "${(it * 100).toInt()}%" } ?: "—"

/** "1 day", "3 days": a count with the right word. */
fun plural(count: Int, one: String, many: String) = "$count ${if (count == 1) one else many}"
