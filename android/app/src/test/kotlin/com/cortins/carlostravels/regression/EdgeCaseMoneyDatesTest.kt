package com.cortins.carlostravels.regression

import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Money
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeCaseMoneyDatesTest {
    @Test
    fun `a currency nobody knows is never shown as euros`() {
        assertEquals("1,00\u00a0ZZZ", Money.format(100, "ZZZ"))
        assertEquals("-12.345,67\u00a0EUE", Money.format(-1234567, "EUE"))
        assertEquals("1,00\u00a0", Money.format(100, ""))
        assertEquals("1,00\u00a0€", Money.format(100, "EUR"))
    }

    @Test
    fun `only currencies on the list are accepted`() {
        for (code in listOf("EUR", "USD", "JPY", "GBP", "MAD", "KWD", "CHF", "MXN")) assertTrue(code, Money.isCurrency(code))
        for (code in listOf("EUE", "ZZZ", "eur", "EU", "EURO", "", "€€€", "E R", "١٢٣")) assertFalse(code, Money.isCurrency(code))
    }

    private val madrid = ZoneId.of("Europe/Madrid")

    private fun at(text: String, zone: ZoneId) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `moving something to the night the clocks change keeps it on that day`() {
        // 02:30 does not exist on 29 March 2026 in Madrid, and happens twice on 25 October.
        val written = at("2026-03-20T02:30:00", madrid)
        for (day in listOf("2026-03-29", "2026-10-25", "2024-02-29", "2026-12-31")) {
            val moved = Dates.onDay(day, written, madrid)
            assertEquals(day, Dates.dayOf(moved, madrid))
        }
        assertEquals("03:30", Dates.time(Dates.onDay("2026-03-29", written, madrid), madrid))
        assertEquals("02:30", Dates.time(Dates.onDay("2026-10-25", written, madrid), madrid))
    }

    @Test
    fun `every zone keeps the chosen day, also across the date line`() {
        for (id in listOf("Pacific/Kiritimati", "Pacific/Pago_Pago", "Asia/Kathmandu", "Australia/Lord_Howe", "America/St_Johns", "UTC")) {
            val zone = ZoneId.of(id)
            for (time in listOf("2026-10-09T00:00:00", "2026-10-09T23:59:59", "2026-10-09T12:00:00")) {
                val moved = Dates.onDay("2026-10-12", at(time, zone), zone)
                assertEquals("$id $time", "2026-10-12", Dates.dayOf(moved, zone))
                assertEquals(time.substring(11, 16), Dates.time(moved, zone))
            }
        }
        // Samoa skipped 30 December 2011 altogether.
        val apia = ZoneId.of("Pacific/Apia")
        Dates.onDay("2011-12-30", at("2011-12-01T10:00:00", apia), apia)
    }

    @Test
    fun `days and instants that make no sense are shown as they are, without failing`() {
        for (day in listOf("", "2026-02-30", "09/10/2026", "+999999999-12-31", "٢٠٢٦-١٠-٠٩", "2026-10-09T10:00")) {
            Dates.short(day); Dates.weekday(day); Dates.full(day); Dates.range(day, "2026-10-09"); Dates.range("2026-10-09", day)
            assertEquals(5L, Dates.onDay(day, 5L, madrid))
        }
        for (millis in listOf(Long.MAX_VALUE, Long.MIN_VALUE, 0L, -1L, Instant.parse("9999-12-31T23:59:59Z").toEpochMilli())) {
            Dates.time(millis, madrid); Dates.dayOf(millis, madrid)
            Dates.onDay("2026-10-09", millis, madrid)
        }
        assertEquals("12–9 oct 2026", Dates.range("2026-10-12", "2026-10-09"))
    }
}
