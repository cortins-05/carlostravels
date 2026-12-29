package com.cortins.carlostravels.domain

import java.math.BigInteger
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Invariants of money over many seeded random cases; every failure prints its seed. */
class MoneyPropertyTest {
    private val currencies = listOf("EUR", "USD", "JPY", "KWD", "CLF")

    private fun uuid(random: Random) = "%08x-0000-4000-8000-%012x".format(random.nextInt(), random.nextLong(1L shl 40))

    private fun amount(random: Random): Long = when (random.nextInt(4)) {
        0 -> random.nextLong(0, 10)
        1 -> random.nextLong(1, 100_000)
        2 -> random.nextLong(1, 100_000_000)
        else -> random.nextLong(1_000_000_000_000L, 1_000_000_000_000_000L)
    }

    @Test
    fun `shares add up, differ by one unit at most and do not depend on order`() {
        for (seed in 0 until 3_000) {
            val random = Random(seed)
            val ids = List(random.nextInt(1, 14)) { uuid(random) }
            val total = amount(random)
            val shares = Ledger.split(total, ids)
            val message = "seed=$seed total=$total ids=$ids"
            assertEquals(message, total, shares.values.sum())
            assertTrue(message, shares.values.max() - shares.values.min() <= 1)
            assertEquals(message, shares, Ledger.split(total, ids.shuffled(random) + ids.first()))
            // The leftover units go to the lowest identifiers.
            val byId = ids.distinct().sorted().map { shares.getValue(it) }
            assertEquals(message, byId.sortedDescending(), byId)
        }
    }

    @Test
    fun `balances are zero sum, settlement clears them and order of the data is irrelevant`() {
        for (seed in 0 until 1_500) {
            val random = Random(seed)
            val people = List(random.nextInt(1, 9)) { uuid(random) }.distinct()
            val base = currencies.random(random)
            val expenses = List(random.nextInt(0, 25)) {
                val currency = currencies.random(random)
                val rate = if (currency == base) "1" else listOf("0.0061", "163.45", "0.92", "3", "0.5", "1.000001").random(random)
                Expense(
                    people.random(random), people.random(random), "x", random.nextLong(1, 10_000_000),
                    currency, rate, Category.OTHER, "2026-10-09",
                    people.shuffled(random).take(random.nextInt(0, people.size + 1)),
                )
            }
            val message = "seed=$seed base=$base people=$people expenses=$expenses"
            val totals = Ledger.totals(expenses, base, people)
            assertEquals(message, 0L, totals.balances.values.sum())
            assertEquals(message, totals.totalMinor, totals.paidByMember.values.sum())

            val left = totals.balances.toMutableMap()
            for (transfer in totals.transfers) {
                assertTrue(message, transfer.amountMinor > 0 && transfer.fromId != transfer.toId)
                left[transfer.fromId] = left.getValue(transfer.fromId) + transfer.amountMinor
                left[transfer.toId] = left.getValue(transfer.toId) - transfer.amountMinor
            }
            assertTrue(message, left.values.all { it == 0L })
            val involved = totals.balances.count { it.value != 0L }
            assertTrue(message, totals.transfers.size <= maxOf(0, involved - 1))

            val shuffled = expenses.shuffled(random)
                .map { it.copy(participantIds = it.participantIds.shuffled(random)) }
            assertEquals(message, totals, Ledger.totals(shuffled, base, people.shuffled(random)))
        }
    }

    /** floor((2 n + d) / 2 d) with whole numbers is half up, written without BigDecimal. */
    private fun expected(amount: Long, from: String, digits: Long, scale: Int, to: String): Long {
        val numerator = BigInteger.valueOf(amount) * BigInteger.valueOf(digits) * BigInteger.TEN.pow(Money.decimals(to))
        val divisor = BigInteger.TEN.pow(scale + Money.decimals(from))
        return ((numerator.shiftLeft(1) + divisor) / divisor.shiftLeft(1)).toLong()
    }

    @Test
    fun `conversion rounds half up exactly, also on the half`() {
        for (seed in 0 until 5_000) {
            val random = Random(seed)
            val from = currencies.random(random)
            val to = currencies.filter { it != from }.random(random)
            val scale = random.nextInt(0, 7)
            // Half of the rates end in 5, which produces many exact halves.
            val digits = random.nextLong(1, 100_000).let { if (random.nextBoolean()) it * 10 + 5 else it }
            val rate = digits.toBigDecimal().movePointLeft(scale).toPlainString()
            val amount = random.nextLong(0, 10_000_000)
            assertEquals(
                "seed=$seed $amount $from x $rate -> $to",
                expected(amount, from, digits, scale, to), Money.toBase(amount, from, rate, to),
            )
        }
    }

    private fun grouped(whole: Long, separator: String) =
        whole.toString().reversed().chunked(3).joinToString(separator).reversed()

    @Test
    fun `what a person types in Spanish or English style is read back exactly`() {
        for (seed in 0 until 5_000) {
            val random = Random(seed)
            val currency = listOf("EUR", "JPY", "KWD").random(random)
            val decimals = Money.decimals(currency)
            val minor = amount(random)
            val unit = listOf(1L, 10L, 100L, 1000L)[decimals]
            val whole = minor / unit
            val fraction = (minor % unit).toString().padStart(decimals, '0')
            val typed = buildList {
                add(Money.toInput(minor, currency))
                if (decimals > 0) {
                    add("$whole.$fraction")
                    add("${grouped(whole, ".")},$fraction")
                    add("${grouped(whole, ",")}.$fraction")
                    add(" ${grouped(whole, " ")},$fraction ")
                } else {
                    add(grouped(whole, "."))
                }
            }
            for (text in typed) {
                assertEquals("seed=$seed '$text' $currency", minor, Money.parse(text, currency))
            }
        }
    }

    @Test
    fun `no typed text crashes the parser or yields a negative or oversized amount`() {
        val alphabet = "0123456789,. -+eE€abc\u00a0\t"
        for (seed in 0 until 20_000) {
            val random = Random(seed)
            val text = String(CharArray(random.nextInt(0, 24)) { alphabet.random(random) })
            val currency = currencies.random(random)
            val result = Money.parse(text, currency)
            assertTrue("seed=$seed '$text'", result == null || result in 0..1_000_000_000_000_000L)
            if (text.any { it == '-' || it == '+' || it == 'e' || it == 'E' }) assertNull("seed=$seed '$text'", result)
        }
    }

    @Test
    fun `a damaged exchange rate from another phone does not break the accounts`() {
        // iOS skips such an expense; computing the totals must never throw, or the trip cannot be opened.
        val good = Expense("a", "a", "x", 100, "EUR", "1", Category.OTHER, "2026-10-09", listOf("a"))
        for (rate in listOf("", "0,9", "abc")) {
            val bad = good.copy(currency = "USD", rateToBase = rate)
            val totals = Ledger.totals(listOf(good, bad), "EUR", listOf("a"))
            assertEquals("rate='$rate'", 0L, totals.balances.values.sum())
        }
    }
}
