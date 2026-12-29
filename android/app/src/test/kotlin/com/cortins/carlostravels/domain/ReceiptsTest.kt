package com.cortins.carlostravels.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptsTest {
    private val receipt = Record("r1", "t", Receipt("m1", "a", 1, "2026-10-09"))

    private fun reading(id: String, device: String, ok: Boolean, millis: Long, amount: Long? = 100) = Record(
        id, "t",
        ReceiptReading("r1", device, millis, ok, merchant = id, amountMinor = amount.takeIf { ok }),
        Hlc(millis, 0, device).encode(),
    )

    private fun expense(id: String, mediaId: String?) = Record(
        id, "t",
        Expense("a", "a", "x", 100, "EUR", "1", Category.OTHER, "2026-10-09", listOf("a"), mediaId),
    )

    @Test
    fun `waits until somebody reads it`() {
        val pending = Receipts.pending(listOf(receipt), emptyList(), emptyList()).single()
        assertEquals(PendingReceipt.State.WAITING, pending.state)
        assertNull(pending.proposal)
    }

    @Test
    fun `two readers at once - the newest reading is proposed`() {
        val readings = listOf(reading("first", "d1", true, 10), reading("second", "d2", true, 11))
        for (order in listOf(readings, readings.reversed())) {
            val pending = Receipts.pending(listOf(receipt), order, emptyList()).single()
            assertEquals(PendingReceipt.State.READY, pending.state)
            assertEquals("second", pending.proposal?.merchant)
        }
    }

    @Test
    fun `what a failed reading did make out is kept for the form`() {
        val failures = listOf(reading("older", "d1", false, 10), reading("newer", "d1", false, 11))
        assertEquals("newer", Receipts.pending(listOf(receipt), failures, emptyList()).single().partial?.merchant)
        val read = failures + reading("good", "d2", true, 5)
        assertNull(Receipts.pending(listOf(receipt), read, emptyList()).single().partial)
    }

    @Test
    fun `a successful reading beats later failures`() {
        val readings = listOf(reading("good", "d1", true, 10), reading("bad", "d2", false, 20))
        assertEquals(PendingReceipt.State.READY, Receipts.pending(listOf(receipt), readings, emptyList()).single().state)
    }

    @Test
    fun `a late reading after confirmation is ignored`() {
        val expenses = listOf(expense("e", "m1"))
        assertTrue(Receipts.pending(listOf(receipt), listOf(reading("late", "d1", true, 99)), expenses).isEmpty())
    }

    @Test
    fun `each device gives up after two failures, others may still try`() {
        val once = listOf(reading("f1", "d1", false, 1))
        val twice = once + reading("f2", "d1", false, 2)
        fun next(readings: List<Record<ReceiptReading>>, device: String, skip: Set<String> = emptySet()) =
            Receipts.nextToRead(Receipts.pending(listOf(receipt), readings, emptyList()), readings, device, skip)

        assertEquals(PendingReceipt.State.FAILED, Receipts.pending(listOf(receipt), once, emptyList()).single().state)
        assertNotNull(next(once, "d1"))
        assertNull(next(twice, "d1"))
        assertNotNull(next(twice, "d2"))
        assertNull(next(once, "d1", skip = setOf("r1")))
        assertNull(next(listOf(reading("ok", "d9", true, 1)), "d1"))
    }

    @Test
    fun `confirming the same ticket twice is detected and nothing is dropped`() {
        val expenses = listOf(expense("e1", "m1"), expense("e2", "m1"), expense("e3", "m2"), expense("e4", null))
        assertEquals(setOf("m1"), Receipts.duplicatedConfirmations(expenses))
    }

    @Test
    fun `pending tickets do not count in totals`() {
        val state = TripState(
            Record("t", "t", Trip("x", "2026-10-09", "2026-10-10", "EUR")),
            receipts = listOf(receipt),
            readings = listOf(reading("ok", "d", true, 1, amount = 5000)),
        )
        assertEquals(0L, state.totals.totalMinor)
        assertEquals(1, state.pending.size)
    }
}
