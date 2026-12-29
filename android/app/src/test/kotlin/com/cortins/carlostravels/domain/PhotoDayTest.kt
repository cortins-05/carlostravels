package com.cortins.carlostravels.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoDayTest {
    private val trip = Trip("Lisboa", "2026-10-09", "2026-10-12", "EUR")
    private val open = "2026-10-10"

    private fun of(day: String?, on: Trip = trip) =
        PhotoDay.of(day, day?.let { Dates.onDay(it, 45_000_000L) }, on, open, 0)

    @Test
    fun `the eve, the trip and the day after keep their own date`() {
        for (day in listOf("2026-10-08", "2026-10-09", "2026-10-12", "2026-10-13")) {
            assertEquals(day, of(day).day)
            assertEquals(day, false, of(day).outsideTrip)
        }
    }

    @Test
    fun `two days out or another year goes to the open day, at its own time`() {
        for (day in listOf("2026-10-07", "2026-10-14", "2019-05-03", "2031-01-01")) {
            val landing = of(day)
            assertEquals(open, landing.day)
            assertEquals(day, true, landing.outsideTrip)
            assertEquals(Dates.onDay(open, Dates.onDay(day, 45_000_000L)), landing.takenAt)
        }
    }

    @Test
    fun `no date goes to the open day without a question`() {
        val landing = PhotoDay.of(null, null, trip, open, 45_000_000L)
        assertEquals(PhotoDay.Landing(open, Dates.onDay(open, 45_000_000L), false), landing)
    }

    @Test
    fun `with unreadable trip dates the photo keeps its own`() {
        val landing = of("2019-05-03", Trip("x", "", "not a date", "EUR"))
        assertEquals("2019-05-03", landing.day)
        assertEquals(false, landing.outsideTrip)
    }
}
