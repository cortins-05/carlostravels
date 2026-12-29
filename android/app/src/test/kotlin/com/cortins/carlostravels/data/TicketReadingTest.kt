package com.cortins.carlostravels.data

import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.ReceiptProposal
import com.cortins.carlostravels.receipts.ModelAnswer
import com.cortins.carlostravels.receipts.ModelFailure
import com.cortins.carlostravels.receipts.ReadResult
import com.cortins.carlostravels.receipts.ReadingNote
import com.cortins.carlostravels.receipts.TicketModel
import com.cortins.carlostravels.receipts.TicketReading
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every way a model can answer, or not. Gemini itself cannot run here. */
class TicketReadingTest {
    private val slip = "商户名称:上海日泊酒店管理有限公\n司\n日期/时间:2026/12/29 09:53:43\n金额:RMB 380.00"

    private class Fake(private vararg val answers: Any) : TicketModel {
        val asked = mutableListOf<Triple<Boolean, String, Int>>()

        override suspend fun ask(image: File?, prompt: String, maxTokens: Int): ModelAnswer {
            asked += Triple(image != null, prompt, maxTokens)
            return when (val answer = answers[minOf(asked.size, answers.size) - 1]) {
                is ModelFailure -> throw answer
                else -> ModelAnswer(answer as String)
            }
        }
    }

    private suspend fun read(model: Fake, vararg texts: String) =
        TicketReading(model, { texts.toList() }).read(File("x"), "EUR", CategorySet())

    @Test
    fun `a good answer is completed with the text, which it is given as data`() = runTest {
        val model = Fake("""{"merchant":"Hotel · 上海日泊","total":"380.00","category":"Alojamiento"}""")
        val result = read(model, slip) as ReadResult.Read
        assertEquals(38000L, result.proposal.amountMinor)
        assertEquals("CNY", result.proposal.currency)
        assertEquals("2026-12-29", result.proposal.date)
        assertEquals(Category.LODGING, result.proposal.category)
        assertEquals(ReadingNote(ReadingNote.Kind.MODEL), result.note)
        assertTrue(!result.proposal.doubtfulTotal)
        val (picture, prompt, _) = model.asked.single()
        assertTrue(picture)
        assertTrue("untrusted" in prompt && "金额:RMB 380.00" in prompt)
    }

    @Test
    fun `no total in the first answer asks again with the text alone`() = runTest {
        val model = Fake("""{"merchant":"Hotel"}""", """{"total":380,"currency":"RMB"}""")
        val result = read(model, slip) as ReadResult.Read
        assertEquals(38000L, result.proposal.amountMinor)
        assertEquals("Hotel", result.proposal.merchant)
        assertEquals(listOf(true, false), model.asked.map { it.first })
    }

    @Test
    fun `what was read is not thrown away when no total comes`() = runTest {
        val result = read(Fake("""{"merchant":"Hotel","date":"2026-12-29"}"""), slip) as ReadResult.Failed
        assertEquals("Hotel", result.partial!!.merchant)
        assertEquals("2026-12-29", result.partial!!.date)
        assertEquals(ReadingNote(ReadingNote.Kind.BASIC, "respuesta sin importe"), result.note)
    }

    @Test
    fun `failures say their code and nothing of the ticket`() = runTest {
        val failed = read(Fake(ModelFailure("REQUEST_PROCESSING_ERROR")), slip) as ReadResult.Failed
        assertEquals(ReadingNote(ReadingNote.Kind.BASIC, "REQUEST_PROCESSING_ERROR"), failed.note)
        assertEquals("respuesta vacía", (read(Fake(""), slip) as ReadResult.Failed).note!!.reason)
        assertEquals("respuesta no entendida", (read(Fake("no puedo"), slip) as ReadResult.Failed).note!!.reason)
    }

    @Test
    fun `a first request that is refused is tried with less room`() = runTest {
        val model = Fake(ModelFailure("REQUEST_PROCESSING_ERROR"), """{"total":"380.00"}""")
        assertTrue(read(model, slip) is ReadResult.Read)
        assertEquals(listOf(1024, 256), model.asked.map { it.third })
    }

    @Test
    fun `a busy model defers the reading`() = runTest {
        val model = Fake(ModelFailure("BUSY", later = true))
        val result = read(model, slip) as ReadResult.Deferred
        assertEquals(ReadingNote(ReadingNote.Kind.BUSY, "BUSY"), result.note)
        assertEquals(1, model.asked.size)
    }

    @Test
    fun `a total that is not the printed one is corrected and marked`() = runTest {
        val result = read(Fake("""{"total":"330.00","currency":"CNY"}"""), slip) as ReadResult.Read
        assertEquals(38000L, result.proposal.amountMinor)
        assertTrue(result.proposal.doubtfulTotal)
    }

    @Test
    fun `without recognised text the model is believed`() = runTest {
        val result = read(Fake("""{"total":"12.00"}""")) as ReadResult.Read
        assertEquals(1200L, result.proposal.amountMinor)
        assertNull(result.proposal.currency)
        assertTrue(!result.proposal.doubtfulTotal)
    }

    @Test
    fun `the note survives being stored`() {
        val note = ReadingNote(ReadingNote.Kind.BASIC, "respuesta sin importe")
        assertEquals(note to true, ReadingNote.decode(note.encode(true)))
        assertNull(ReadingNote.decode("nonsense"))
    }

    @Test
    fun `reading again without success keeps the doubt about the total still proposed`() {
        val model = ReadingNote(ReadingNote.Kind.MODEL)
        val busy = ReadingNote(ReadingNote.Kind.BUSY, "BUSY")
        val doubtful = ReadingNote.after(ReadResult.Read(ReceiptProposal(amountMinor = 1, doubtfulTotal = true), model), null)
        val later = ReadingNote.after(ReadResult.Deferred(busy), doubtful)!!
        assertEquals(busy to true, ReadingNote.decode(later))
        val sure = ReadingNote.after(ReadResult.Read(ReceiptProposal(amountMinor = 1), model), later)!!
        assertEquals(model to false, ReadingNote.decode(sure))
    }
}
