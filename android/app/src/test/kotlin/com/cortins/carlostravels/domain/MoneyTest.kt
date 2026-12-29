package com.cortins.carlostravels.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyTest {
    @Test
    fun `decimals follow ISO 4217`() {
        assertEquals(2, Money.decimals("EUR"))
        assertEquals(0, Money.decimals("JPY"))
        assertEquals(3, Money.decimals("KWD"))
        assertEquals(2, Money.decimals("HUF"))
    }

    @Test
    fun `parses what people type`() {
        assertEquals(1250L, Money.parse("12,50", "EUR"))
        assertEquals(1250L, Money.parse("12.5", "EUR"))
        assertEquals(123456L, Money.parse("1.234,56", "EUR"))
        assertEquals(123456L, Money.parse("1,234.56", "EUR"))
        assertEquals(123400L, Money.parse("1.234", "EUR"))
        assertEquals(1234L, Money.parse("1.234", "KWD"))
        assertEquals(1500L, Money.parse("1500", "JPY"))
        assertEquals(1500L, Money.parse("1.500", "JPY"))
        assertNull(Money.parse("12,345", "EUR"))
        assertNull(Money.parse("1,5", "JPY"))
        assertNull(Money.parse("-3", "EUR"))
        assertNull(Money.parse("abc", "EUR"))
        assertNull(Money.parse("", "EUR"))
        assertNull(Money.parse("99999999999999999999", "EUR"))
    }

    @Test
    fun `parses rates`() {
        assertEquals("0.92", Money.parseRate("0,9200"))
        assertEquals("160", Money.parseRate("160"))
        assertNull(Money.parseRate("0"))
        assertNull(Money.parseRate("-1"))
        assertNull(Money.parseRate("x"))
    }

    @Test
    fun `converts between currencies with different decimals, rounding half up`() {
        assertEquals(1250L, Money.toBase(1250, "EUR", "1", "EUR"))
        // 1000 yen at 0.00625 euros each = 6.25 euros.
        assertEquals(625L, Money.toBase(1000, "JPY", "0.00625", "EUR"))
        // 1.000 dinar at 3 euros.
        assertEquals(300L, Money.toBase(1000, "KWD", "3", "EUR"))
        // 1.00 euro at 160.5 yen rounds 160.5 up.
        assertEquals(161L, Money.toBase(100, "EUR", "160.5", "JPY"))
        assertEquals(1L, Money.toBase(1, "USD", "0.5", "EUR"))
        assertEquals(0L, Money.toBase(1, "USD", "0.49", "EUR"))
    }

    @Test
    fun `formats for Spain`() {
        assertEquals("902,40 €", Money.format(90240, "EUR").replace('\u00a0', ' '))
        assertEquals("420,00", Money.formatNumber(42000, "EUR"))
        assertEquals("1,500", Money.toInput(1500, "KWD"))
    }
}
