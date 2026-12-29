package com.cortins.carlostravels.domain

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlcTest {
    @Test
    fun `encodes with fixed widths so that text order is time order`() {
        assertEquals("001767225600000-0003-dev", Hlc(1767225600000, 3, "dev").encode())
        assertTrue(Hlc(999, 0, "z").encode() < Hlc(1000, 0, "a").encode())
        assertTrue(Hlc(1000, 9, "z").encode() < Hlc(1000, 10, "a").encode())
        assertEquals(Hlc(5, 6, "a-b-c"), Hlc.parse(Hlc(5, 6, "a-b-c").encode()))
        assertNull(Hlc.parse("garbage"))
    }

    @Test
    fun `is strictly increasing even when the wall clock goes back`() {
        var now = 5_000L
        val clock = HlcClock("a") { now }
        val stamps = mutableListOf(clock.tick(), clock.tick())
        now = 10
        stamps += clock.tick()
        now = 6_000
        stamps += clock.tick()
        assertEquals(stamps.sorted(), stamps)
        assertEquals(stamps.size, stamps.toSet().size)
    }

    @Test
    fun `moves past timestamps seen from others`() {
        val clock = HlcClock("a") { 100 }
        val remote = Hlc(9_000, 4, "b").encode()
        clock.observe(remote)
        assertTrue(clock.tick() > remote)
    }

    @Test
    fun `counter overflow moves to the next millisecond`() {
        val clock = HlcClock("a") { 100 }
        clock.observe(Hlc(100, Hlc.MAX_COUNTER, "b").encode())
        assertEquals(Hlc(101, 0, "a").encode(), clock.tick())
    }
}

class EventCodecTest {
    private val expense = Expense("a", "a", "Cena", 8640, "EUR", "1", Category.FOOD, "2026-10-09", listOf("a", "b"))

    private fun event(data: JsonObject) =
        Event("e1", EntityType.EXPENSE, "x1", "t1", Op.PUT, Hlc(1, 0, "d").encode(), data)

    @Test
    fun `round trips a batch and omits absent optional fields`() {
        val batch = Batch(1, "d", 12, listOf(event(EventCodec.encodeData(expense))))
        val text = EventCodec.encodeBatch(batch)
        assertTrue("receiptMediaId" !in text)
        assertEquals(BatchDecodeResult.Ok(batch), EventCodec.decodeBatch(text))
        assertEquals(expense, EventCodec.decodeData(Expense.serializer(), batch.events[0].data))
    }

    @Test
    fun `ignores unknown fields`() {
        val text = """{"v":1,"deviceId":"d","seq":1,"extra":true,"events":[{"id":"e","entity":"note",
            "entityId":"n","tripId":"t","op":"put","hlc":"h","new":1,
            "data":{"authorId":"a","text":"hola","createdAt":5,"day":"2026-10-09","mood":"happy"}}]}"""
        val batch = (EventCodec.decodeBatch(text) as BatchDecodeResult.Ok).batch
        assertEquals("hola", EventCodec.decodeData(Note.serializer(), batch.events[0].data)?.text)
    }

    @Test
    fun `photo original is optional and keeps its fields`() {
        val photo = Photo("m", "a", 1, "2026-10-09", width = 10, height = 20)
        assertTrue("original" !in EventCodec.encodeData(photo))
        val withOriginal = photo.copy(original = OriginalFile("heic", "image/heic", 123, "ab"))
        val data = EventCodec.encodeData(withOriginal)
        assertTrue("original" in data)
        assertEquals(withOriginal, EventCodec.decodeData(Photo.serializer(), data))
    }

    @Test
    fun `reports newer versions instead of applying or failing`() {
        val result = EventCodec.decodeBatch("""{"v":2,"something":"else"}""")
        assertEquals(BatchDecodeResult.NeedsUpdate(2), result)
    }

    @Test
    fun `rejects rubbish`() {
        assertEquals(BatchDecodeResult.Invalid, EventCodec.decodeBatch("not json"))
        assertEquals(BatchDecodeResult.Invalid, EventCodec.decodeBatch("""{"events":[]}"""))
        assertNull(EventCodec.decodeData(Note.serializer(), JsonObject(emptyMap())))
        assertEquals("2026-10-09", EventCodec.encodeData(Note("a", "b", 1, "2026-10-09"))["day"]?.jsonPrimitive?.content)
    }
}
