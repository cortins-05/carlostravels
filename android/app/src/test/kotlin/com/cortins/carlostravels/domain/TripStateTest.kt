package com.cortins.carlostravels.domain

import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class TripStateTest {
    private val trip = Record("t", "t", Trip("x", "2026-10-09", "2026-10-11", "EUR"))

    private fun photo(id: String, day: String, time: Long, lat: Double?, lng: Double?) =
        Record(id, "t", Photo(id, "a", time, day, lat, lng, width = 1, height = 1))

    @Test
    fun `days are the trip range plus days with content`() {
        val state = TripState(trip, photos = listOf(photo("p", "2026-10-12", 1, null, null)))
        assertEquals(listOf("2026-10-09", "2026-10-10", "2026-10-11", "2026-10-12"), state.days)
    }

    @Test
    fun `nearby things of a day make one stop, in time order`() {
        val state = TripState(
            trip,
            photos = listOf(
                photo("b", "2026-10-10", 20, 38.6916, -9.2160),
                photo("a", "2026-10-09", 10, 38.7120, -9.1300),
                photo("c", "2026-10-10", 30, 38.6917, -9.2161),
                photo("none", "2026-10-10", 40, null, null),
            ),
            places = listOf(Record("pl", "t", Place("a", "Sintra", 38.7979, -9.3903, 50, "2026-10-10"))),
        )
        val stops = Stops.of(state)
        assertEquals(listOf(1, 2, 2), stops.map { it.dayNumber })
        assertEquals(listOf("b", "c"), stops[1].photoMediaIds)
        assertEquals("Sintra", stops[2].name)
    }

    @Test
    fun `labels are Spanish`() {
        assertEquals("Vie 9", Dates.short("2026-10-09"))
        assertEquals("9–12 oct 2026", Dates.range("2026-10-09", "2026-10-12"))
        assertEquals("30 sept – 2 oct 2026", Dates.range("2026-09-30", "2026-10-02"))
        val madrid = ZoneId.of("Europe/Madrid")
        val moved = Dates.onDay("2026-10-10", 1791540000000, madrid)
        assertEquals("2026-10-10", Dates.dayOf(moved, madrid))
        assertEquals(Dates.time(1791540000000, madrid), Dates.time(moved, madrid))
    }
}
