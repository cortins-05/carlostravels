package com.cortins.carlostravels.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PlacePhotoDataTest {
    private val old = """{"mediaId":"m","authorId":"a","takenAt":1,"day":"2026-10-10","width":4,"height":3}"""

    @Test
    fun `a photo written before places had photos loads, and is written the same way`() {
        val photo = EventCodec.json.decodeFromString<Photo>(old)
        assertNull(photo.placeId)
        assertFalse("placeId" in EventCodec.json.encodeToString(photo))
    }

    @Test
    fun `a photo shows with its place only while it exists on the same day`() {
        val photo = Photo("m", "a", 1, "2026-10-10", width = 4, height = 3, placeId = "p")
        val place = Record("p", "t", Place("a", "Torre", 1.0, 2.0, 1, "2026-10-10"))
        fun state(places: List<Record<Place>>) = TripState(
            Record("t", "t", Trip("x", "2026-10-09", "2026-10-12", "EUR")),
            emptyList(), listOf(Record("f", "t", photo)), emptyList(), places, emptyList(), emptyList(), emptyList(), "a",
        )
        assertEquals("p", state(listOf(place)).placeOf(photo))
        assertNull(state(emptyList()).placeOf(photo))
        assertNull(state(listOf(place.copy(value = place.value.copy(day = "2026-10-11")))).placeOf(photo))
    }
}
