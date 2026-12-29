package com.cortins.carlostravels.domain

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LedgerTest {
    private fun expense(payer: String, amount: Long, among: List<String>, currency: String = "EUR", rate: String = "1") =
        Expense(payer, payer, "x", amount, currency, rate, Category.OTHER, "2026-10-09", among)

    @Test
    fun `leftover cents go one by one in id order`() {
        val shares = Ledger.split(100, listOf("c", "a", "b"))
        assertEquals(mapOf("a" to 34L, "b" to 33L, "c" to 33L), shares)
        assertEquals(shares, Ledger.split(100, listOf("b", "c", "a", "a")))
        assertEquals(mapOf("a" to 1L, "b" to 1L, "c" to 0L), Ledger.split(2, listOf("c", "b", "a")))
        assertTrue(Ledger.split(10, emptyList()).isEmpty())
    }

    @Test
    fun `reproduces the accounts of the design`() {
        val all = listOf("ana", "marta", "luis", "pablo")
        val amounts = listOf(
            "ana" to 42000L, "luis" to 8640L, "marta" to 2720L, "pablo" to 1560L, "marta" to 7280L,
            "pablo" to 1840L, "ana" to 8000L, "luis" to 6400L, "marta" to 9600L, "pablo" to 2200L,
        )
        val totals = Ledger.totals(amounts.map { expense(it.first, it.second, all) }, "EUR", all)
        assertEquals(90240L, totals.totalMinor)
        assertEquals(22560L, totals.perPersonMinor)
        assertEquals(50000L, totals.paidByMember["ana"])
        assertEquals(
            listOf(Transfer("pablo", "ana", 16960), Transfer("luis", "ana", 7520), Transfer("marta", "ana", 2960)),
            totals.transfers,
        )
    }

    @Test
    fun `balances sum to zero and settling clears them, whatever the data`() {
        val random = Random(3)
        val people = listOf("a", "b", "c", "d", "e")
        repeat(300) {
            val expenses = (1..random.nextInt(1, 20)).map {
                val currency = listOf("EUR", "JPY", "KWD").random(random)
                expense(
                    people.random(random), random.nextLong(1, 1_000_000),
                    people.shuffled(random).take(random.nextInt(1, people.size + 1)),
                    currency, if (currency == "EUR") "1" else "0.0137",
                )
            }
            val balances = Ledger.balances(expenses, "EUR")
            assertEquals(0L, balances.values.sum())
            val left = balances.toMutableMap()
            val transfers = Ledger.settle(balances)
            transfers.forEach {
                assertTrue(it.amountMinor > 0)
                left[it.fromId] = left.getValue(it.fromId) + it.amountMinor
                left[it.toId] = left.getValue(it.toId) - it.amountMinor
            }
            assertTrue(left.values.all { value -> value == 0L })
            assertTrue(transfers.size < people.size)
        }
    }

    @Test
    fun `ties are broken by id`() {
        val transfers = Ledger.settle(mapOf("d" to -10L, "c" to -10L, "b" to 10L, "a" to 10L))
        assertEquals(listOf(Transfer("c", "a", 10), Transfer("d", "b", 10)), transfers)
    }

    @Test
    fun `no per person figure when expenses are not shared by everyone`() {
        val totals = Ledger.totals(listOf(expense("a", 100, listOf("a"))), "EUR", listOf("a", "b"))
        assertNull(totals.perPersonMinor)
    }
}
