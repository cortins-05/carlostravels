package com.cortins.carlostravels.data

import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Receipt
import com.cortins.carlostravels.domain.ReceiptItem
import com.cortins.carlostravels.domain.ReceiptProposal
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.receipts.AiReceiptReader
import com.cortins.carlostravels.receipts.LINES_TIMEOUT
import com.cortins.carlostravels.receipts.ModelDownload
import com.cortins.carlostravels.receipts.ModelStatus
import com.cortins.carlostravels.receipts.ReadResult
import com.cortins.carlostravels.receipts.ReceiptProcessor
import com.cortins.carlostravels.receipts.linesOf
import java.io.File
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The lines are a second request: whatever it does, the total is already stored. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LinesReadingTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val db = testDatabase()
    private var now = 1L
    private val repository = TripRepository(db, "me") { now++ }
    private val line = ReceiptItem("l", "Sopa", amountMinor = 300)

    private inner class Reader(
        var main: ReadResult = ReadResult.Read(ReceiptProposal("Bar", amountMinor = 900, currency = "JPY")),
        var lines: suspend () -> List<ReceiptItem> = { listOf(line) },
    ) : AiReceiptReader {
        val asked = mutableListOf<String>()
        override suspend fun status() = ModelStatus.AVAILABLE
        override fun download() = emptyFlow<ModelDownload>()
        override suspend fun read(image: File, baseCurrency: String, categories: CategorySet) = main
        override suspend fun readItems(image: File, currency: String, categories: CategorySet): List<ReceiptItem> {
            asked += currency
            // The total is stored before the lines are asked for.
            assertEquals(900L, state().readings.single().value.amountMinor)
            return lines()
        }
    }

    @Before
    fun ticket() = runBlocking {
        repository.put(EntityType.TRIP, "t", "t", Trip("x", "2026-10-09", "2026-10-09", "EUR"))
        File(folder.root, "m.jpg").writeText("x")
        repository.put(EntityType.RECEIPT, "t", "r", Receipt("m", "a", 1, "2026-10-09"))
    }

    @After
    fun close() = db.close()

    private suspend fun state() = repository.tripStateNow("t")!!

    private suspend fun drain(reader: Reader) =
        ReceiptProcessor(repository, reader, { File(folder.root, "$it.jpg") }) { now++ }.drain()

    @Test
    fun `the lines join the same reading, asked in the currency of the ticket`() = runBlocking {
        val reader = Reader()
        drain(reader)
        assertEquals(listOf("JPY"), reader.asked)
        val reading = state().readings.single().value
        assertEquals(listOf(line), reading.items)
        assertEquals(listOf(line), state().pending.single().proposal!!.items)
    }

    @Test
    fun `a failure or an empty answer leaves the reading with its total`() = runBlocking {
        drain(Reader(lines = { error("the model fell over") }))
        val reading = state().readings.single().value
        assertEquals(true, reading.ok)
        assertEquals(900L, reading.amountMinor)
        assertNull(reading.items)
    }

    @Test
    fun `no lines are asked for when the total could not be read`() = runBlocking {
        val reader = Reader(main = ReadResult.Failed(), lines = { error("not to be called") })
        drain(reader)
        assertEquals(emptyList<String>(), reader.asked)
    }

    @Test
    fun `a model that never answers is given up on`() = runTest {
        val reader = object : AiReceiptReader by Reader() {
            override suspend fun readItems(image: File, currency: String, categories: CategorySet): List<ReceiptItem> = awaitCancellation()
        }
        assertEquals(emptyList<ReceiptItem>(), reader.linesOf(File("x"), "EUR", CategorySet()))
        assertEquals(LINES_TIMEOUT, currentTime)
    }
}
