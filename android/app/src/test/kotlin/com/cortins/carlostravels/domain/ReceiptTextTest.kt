package com.cortins.carlostravels.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrReceiptParserTest {
    private fun parse(text: String) = OcrReceiptParser.parse(text.trimIndent(), "EUR")

    @Test
    fun `reads a Spanish restaurant ticket`() {
        val result = parse(
            """
            RESTAURANTE LA MAR
            NIF B12345678
            12/10/2026 21:34
            2 Paella 36,00
            SUBTOTAL 36,00
            IVA 10% 3,27
            TOTAL 39,60 €
            EFECTIVO 50,00
            CAMBIO 10,40
            """,
        )
        assertEquals("RESTAURANTE LA MAR", result.merchant)
        assertEquals("2026-10-12", result.date)
        assertEquals(3960L, result.amountMinor)
        assertEquals("EUR", result.currency)
        assertEquals(Category.FOOD, result.category)
    }

    @Test
    fun `takes the amount from the next line and handles thousands`() {
        val result = parse("HOTEL SOL\nIMPORTE\n1.234,50\n2026-10-09")
        assertEquals(123450L, result.amountMinor)
        assertEquals(Category.LODGING, result.category)
        assertEquals("2026-10-09", result.date)
    }

    @Test
    fun `leaves doubtful fields empty`() {
        val result = parse(
            """
            1234
            TOTAL 10,00
            TOTAL 12,00
            01/02/2026
            03/02/2026
            USD EUR
            """,
        )
        assertNull(result.amountMinor)
        assertNull(result.date)
        assertNull(result.currency)
        assertNull(result.merchant)
        assertTrue(!result.ok)
    }

    @Test
    fun `ignores impossible dates and percentages`() {
        val result = parse("Tienda\n31/02/2026\nTOTAL 21,00%")
        assertNull(result.date)
        assertNull(result.amountMinor)
    }
}

class ModelAnswerParserTest {
    @Test
    fun `reads the JSON answer even with text around it`() {
        val answer = """Sure:
            ```json
            {"merchant":"Pastéis de Belém","date":"2026-10-10","total":"15.60","currency":"eur","category":"food"}
            ```"""
        val result = ModelAnswerParser.parse(answer, "EUR")!!
        assertEquals(ReceiptProposal("Pastéis de Belém", "2026-10-10", 1560, "EUR", Category.FOOD), result)
        assertTrue(result.ok)
    }

    @Test
    fun `drops values that do not validate`() {
        val result = ModelAnswerParser.parse(
            """{"merchant":"null","date":"2026-13-40","total":"-4","currency":"XXXX","category":"party"}""",
            "EUR",
        )!!
        assertEquals(ReceiptProposal(), result)
    }

    @Test
    fun `numbers and yen are accepted`() {
        val result = ModelAnswerParser.parse("""{"total":1500,"currency":"JPY"}""", "EUR")!!
        assertEquals(1500L, result.amountMinor)
    }

    @Test
    fun `not JSON is not a proposal`() {
        assertNull(ModelAnswerParser.parse("I cannot read it", "EUR"))
        assertNull(ModelAnswerParser.parse("{oops", "EUR"))
    }
}
