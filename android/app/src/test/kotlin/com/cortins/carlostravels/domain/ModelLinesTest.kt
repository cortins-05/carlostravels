package com.cortins.carlostravels.domain

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the model may answer about the lines of a ticket, sensible or not. */
class ModelLinesTest {
    private var next = 0

    /** By default every figure the model gives is also written on the ticket. */
    private fun parse(answer: String, currency: String = "EUR", truncated: Boolean = false, ticket: String = answer) =
        ModelLinesParser.parse(answer, currency, ticket.replace("|", " "), truncated) { "l${next++}" }

    private fun List<ReceiptItem>.short() = map { "${it.name}/${it.quantity}/${it.amountMinor}/${it.category}" }

    @Test
    fun `reads lines, with their decorations`() {
        val answer = """
            ```
            name|quantity|amount|category
            Bacalhau|2|27.00|food
            - Vinho verde | 1 | 9,50 € | food
            | Pastel de nata | 3x | 4.20 |
            Descuento|1|-2.00|null
            Agua|1.50
            Pan|0.5|1.10|bread
            ```
        """.trimIndent()
        assertEquals(
            listOf(
                "Bacalhau/2/2700/food", "Vinho verde/1/950/food", "Pastel de nata/3/420/null",
                "Descuento/1/-200/null", "Agua/null/150/null", "Pan/0.5/110/null",
            ),
            parse(answer).short(),
        )
    }

    @Test
    fun `totals, taxes and payment are not lines`() {
        val answer = "Café|1|1.20\nSUBTOTAL|1.20\nIVA 10%|0.12\nTOTAL|1.32\nTotal a pagar|1.32\n" +
            "Base imponible|1.20\nEfectivo|5.00\nCámbio|3.68\nTarjeta VISA|1.32\nIvanhoe|1|1.00"
        assertEquals(listOf("Café/1/120/null", "Ivanhoe/1/100/null"), parse(answer).short())
    }

    @Test
    fun `punctuation around a name does not hide a total`() {
        val answer = "TOTAL:|1.32\n *Total* |1.32\n\"IVA:\"|0.12\n- Efectivo -|5.00\n¡Cambio!|3.68\n" +
            "[TOTAL A PAGAR]|1.32\nCafé (solo)|1|1.20"
        assertEquals(listOf("Café (solo)/1/120/null"), parse(answer).short())
    }

    @Test
    fun `prose and nonsense give nothing`() {
        for (answer in listOf("", "NONE", "I cannot read this receipt.", "{\"items\": null}", "|||||", "|---|---|")) {
            assertEquals(answer, emptyList<ReceiptItem>(), parse(answer))
        }
    }

    @Test
    fun `a hallucinated or unreadable amount is left at zero to be checked`() {
        val ticket = "CASA X\nSopa 3,50\nDescuento -1,00\nTOTAL 2,50"
        assertEquals(
            listOf("Sopa/1/350/null", "Descuento/1/-100/null", "Langosta/1/0/null", "Pan/1/0/null"),
            parse("Sopa|1|3.50\nDescuento|1|1.00-\nLangosta|1|99.99\nPan|1|?", ticket = ticket).short(),
        )
        // Without recognised text nothing can be checked, so nothing is trusted.
        assertEquals(0L, parse("Sopa|1|3.50", ticket = "").single().amountMinor)
    }

    @Test
    fun `hundreds of lines and a model going round in circles are bounded`() {
        val many = (1..500).joinToString("\n") { "Plato $it|1|$it.00" }
        assertEquals(ModelLinesParser.MAX_LINES, parse(many).size)
        assertEquals(ModelLinesParser.MAX_LINES, parse("Cerveza|1|2.00\n".repeat(400)).size)
    }

    @Test
    fun `an answer cut short loses its half written line`() {
        assertEquals(listOf("Sopa/1/300/null"), parse("Sopa|1|3.00\nLubina|1|1", truncated = true).short())
    }

    @Test
    fun `the amounts follow the currency of the ticket, not the one written`() {
        assertEquals(listOf("Ramen/1/1200/null"), parse("Ramen|1|1200 JPY", "JPY").short())
        // Another currency in the answer cannot be told apart from noise: flagged, not converted.
        assertEquals(0L, parse("Ramen|1|1200 CHF", "JPY").single().amountMinor)
    }

    @Test
    fun `no answer can crash the parser`() {
        val random = Random(4)
        val alphabet = "ab |-*.,0123456789€()\n\t{}\"`x"
        repeat(5_000) {
            val answer = String(CharArray(random.nextInt(0, 200)) { alphabet.random(random) })
            val items = parse(answer, listOf("EUR", "JPY", "KWD").random(random), random.nextBoolean())
            items.forEach {
                assertTrue(it.amountMinor in -Breakdown.MAX_AMOUNT..Breakdown.MAX_AMOUNT)
                assertNull(it.participantIds)
            }
        }
    }

    @Test
    fun `a negative total from the model is no total at all`() {
        assertNull(ModelAnswerParser.parse("""{"total":"-12.00"}""", "EUR")!!.amountMinor)
    }
}
