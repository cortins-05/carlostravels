package com.cortins.carlostravels.domain

import java.math.BigInteger
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BreakdownTest {
    private val people = (1..6).map { "m$it" }

    private fun expense(
        amount: Long, participants: List<String>, items: List<ReceiptItem>?, currency: String = "EUR",
        rate: String = "1",
    ) = Expense("m1", "m1", "x", amount, currency, rate, Category.FOOD, "2026-10-09", participants, items = items)

    private fun Random.amount(): Long = when (nextInt(6)) {
        0 -> 0L
        1 -> -nextLong(1, 5_000)
        2 -> nextLong(1, 5)
        3 -> nextLong(Breakdown.MAX_AMOUNT / 2, Breakdown.MAX_AMOUNT)
        else -> nextLong(1, 100_000)
    }

    private fun Random.expense(): Expense {
        val participants = people.shuffled(this).take(nextInt(1, people.size + 1))
        val items = List(nextInt(0, 25)) {
            ReceiptItem(
                "l$it", "Línea", amountMinor = amount(),
                category = (Category.all + null + "nueva").random(this),
                participantIds = people.shuffled(this).take(nextInt(0, 4)).ifEmpty { null },
            )
        }
        val currency = listOf("EUR", "USD", "JPY", "KWD").random(this)
        val rate = listOf("1", "0.000001", "0.3333", "1.17", "7.5").random(this)
        return expense(nextLong(0, 10_000_000), participants, items.ifEmpty { null }, currency, rate)
    }

    @Test
    fun `shares and categories always add up to the total, and balances to zero`() {
        val random = Random(2026)
        repeat(3_000) { round ->
            val expenses = List(random.nextInt(1, 6)) { random.expense() }
            for (expense in expenses) {
                val total = Ledger.baseAmount(expense, "EUR") ?: continue
                val shares = Ledger.shares(expense, total)
                assertEquals("$round $expense", total, shares.values.sum())
                assertEquals("$round", expense.participantIds.toSet(), shares.keys)
                assertEquals("$round $expense", total, Breakdown.categories(expense, total).values.sum())
                if (Breakdown.applies(expense)) {
                    // In its own currency, the parts are the weights rounded once.
                    assertEquals("$round", expense.amountMinor, Breakdown.shares(expense, expense.amountMinor).values.sum())
                }
            }
            val totals = Ledger.totals(expenses, "EUR", people)
            assertEquals("$round", 0L, totals.balances.values.sum())
            assertEquals("$round", totals.totalMinor, totals.consumedByMember.values.sum())
            assertEquals("$round", totals.totalMinor, totals.byCategory.values.sum())
        }
    }

    @Test
    fun `the order of the lines and of the people changes nothing`() {
        val random = Random(7)
        repeat(300) {
            val expense = random.expense()
            val shuffled = expense.copy(
                participantIds = expense.participantIds.shuffled(random),
                items = expense.items?.shuffled(random),
            )
            val total = Ledger.baseAmount(expense, "EUR") ?: return@repeat
            assertEquals(Ledger.shares(expense, total), Ledger.shares(shuffled, total))
            assertEquals(Breakdown.categories(expense, total), Breakdown.categories(shuffled, total))
        }
    }

    @Test
    fun `without lines the split is the one of always`() {
        val random = Random(9)
        repeat(500) {
            val participants = people.shuffled(random).take(random.nextInt(1, 7))
            val total = random.nextLong(-1_000_000, 1_000_000)
            for (items in listOf(null, emptyList<ReceiptItem>())) {
                assertEquals(
                    Ledger.split(total, participants),
                    Ledger.shares(expense(total, participants, items), total),
                )
            }
        }
    }

    @Test
    fun `largest remainder stays within one unit of the exact share`() {
        val random = Random(3)
        repeat(1_000) {
            val weights = people.associateWith { BigInteger.valueOf(random.nextLong(0, 100_000)) }
            val whole = weights.values.fold(BigInteger.ZERO, BigInteger::add)
            val total = random.nextLong(0, Breakdown.MAX_AMOUNT)
            if (whole.signum() == 0) return@repeat
            for ((id, share) in Breakdown.apportion(total, weights)!!) {
                val off = (share.toBigInteger() * whole - total.toBigInteger() * weights.getValue(id)).abs()
                assertTrue(off < whole)
            }
        }
    }

    @Test
    fun `three lines of one cent among three give one cent each`() {
        val lines = (1..3).map { ReceiptItem("$it", "a", amountMinor = 1) }
        assertEquals(mapOf("m1" to 1L, "m2" to 1L, "m3" to 1L), Ledger.shares(expense(3, people.take(3), lines), 3))
    }

    @Test
    fun `an expense without lines is written exactly as version 0_1_0 wrote it`() {
        val data = EventCodec.encodeData(expense(100, listOf("m1"), null))
        assertEquals(
            """{"authorId":"m1","payerId":"m1","title":"x","amountMinor":100,"currency":"EUR","rateToBase":"1",""" +
                """"category":"food","day":"2026-10-09","participantIds":["m1"]}""",
            data.toString(),
        )
    }

    @Test
    fun `too many lines are ignored as a whole and the expense stays`() {
        val lines = (1..201).joinToString(",") { """{"id":"$it","name":"a","amountMinor":1}""" }
        val data = EventCodec.json.parseToJsonElement(
            """{"authorId":"m1","payerId":"m1","title":"x","amountMinor":100,"currency":"EUR","rateToBase":"1",
               "category":"food","day":"2026-10-09","participantIds":["m1"],"items":[$lines]}""",
        ) as kotlinx.serialization.json.JsonObject
        val read = EventCodec.decodeData(Expense.serializer(), data)!!
        assertTrue(read.items.isNullOrEmpty())
        assertNull(Breakdown.unitemized(read))
    }
}
