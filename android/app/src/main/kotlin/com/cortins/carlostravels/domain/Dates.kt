package com.cortins.carlostravels.domain

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Spanish labels for calendar days and instants. */
object Dates {
    private val spain = Locale.forLanguageTag("es-ES")
    private val weekdayShort = listOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom")
    private val weekdayLong = listOf("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo")
    private val months = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sept", "oct", "nov", "dic")

    private fun parse(day: String): LocalDate? = try {
        LocalDate.parse(day)
    } catch (_: DateTimeException) {
        null
    }

    /** "Vie 9" */
    fun short(day: String): String =
        parse(day)?.let { "${weekdayShort[it.dayOfWeek.value - 1]} ${it.dayOfMonth}" } ?: day

    fun weekday(day: String): String = parse(day)?.let { weekdayLong[it.dayOfWeek.value - 1] } ?: day

    /** "9 oct 2026" */
    fun full(day: String): String =
        parse(day)?.let { "${it.dayOfMonth} ${months[it.monthValue - 1]} ${it.year}" } ?: day

    /** "9–12 oct 2026" */
    fun range(start: String, end: String): String {
        val a = parse(start) ?: return start
        val b = parse(end) ?: return full(start)
        return when {
            a == b -> full(start)
            a.year == b.year && a.month == b.month -> "${a.dayOfMonth}–${full(end)}"
            a.year == b.year -> "${a.dayOfMonth} ${months[a.monthValue - 1]} – ${full(end)}"
            else -> "${full(start)} – ${full(end)}"
        }
    }

    fun time(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern("HH:mm", spain).format(Instant.ofEpochMilli(millis).atZone(zone))

    fun dayOf(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toString()

    /** The same time of day as [millis], moved to [day]. */
    fun onDay(day: String, millis: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val date = parse(day) ?: return millis
        return try {
            val time = Instant.ofEpochMilli(millis).atZone(zone).toLocalTime()
            LocalDateTime.of(date, time).atZone(zone).toInstant().toEpochMilli()
        } catch (_: DateTimeException) {
            millis
        } catch (_: ArithmeticException) {
            // A year too far away to count in milliseconds.
            millis
        }
    }
}
