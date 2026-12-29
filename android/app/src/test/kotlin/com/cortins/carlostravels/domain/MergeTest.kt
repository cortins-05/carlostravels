package com.cortins.carlostravels.domain

import kotlin.random.Random
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MergeTest {
    private fun event(entity: String, id: String, millis: Long, device: String, op: String = Op.PUT) = Event(
        id = "$entity-$id-$millis-$device", entity = entity, entityId = id, tripId = "t", op = op,
        hlc = Hlc(millis, 0, device).encode(),
        data = if (op == Op.PUT) JsonObject(mapOf("v" to JsonPrimitive("$millis-$device"))) else JsonObject(emptyMap()),
    )

    @Test
    fun `newest write wins and repeats change nothing`() {
        val first = Merge.apply(null, event("note", "1", 10, "a"))!!
        assertNull(Merge.apply(first, event("note", "1", 10, "a")))
        assertNull(Merge.apply(first, event("note", "1", 9, "b")))
        val second = Merge.apply(first, event("note", "1", 10, "b"))!!
        assertEquals(JsonPrimitive("10-b"), second.data["v"])
    }

    @Test
    fun `delete is a tombstone that older puts cannot undo`() {
        val deleted = Merge.apply(null, event("note", "1", 20, "a", Op.DELETE))!!
        assertTrue(deleted.deleted)
        assertNull(Merge.apply(deleted, event("note", "1", 10, "b")))
    }

    @Test
    fun `unknown operations are ignored`() {
        assertNull(Merge.apply(null, event("note", "1", 1, "a", "patch")))
    }

    @Test
    fun `every order with duplicates gives the same state`() {
        val random = Random(7)
        val events = (1..200).map {
            event(
                entity = listOf(EntityType.NOTE, EntityType.RECEIPT, EntityType.RECEIPT_READING).random(random),
                id = random.nextInt(8).toString(),
                millis = random.nextLong(1, 60),
                device = listOf("a", "b", "c").random(random),
                op = if (random.nextInt(5) == 0) Op.DELETE else Op.PUT,
            )
        }.distinctBy { it.hlc to (it.entity to it.entityId) }
        val expected = Merge.applyAll(emptyMap(), events)
        repeat(50) {
            val shuffled = (events + events.shuffled(random).take(40)).shuffled(random)
            assertEquals(expected, Merge.applyAll(emptyMap(), shuffled))
        }
    }
}
