package com.cortins.carlostravels.data

import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.PendingReceipt
import com.cortins.carlostravels.domain.Receipt
import com.cortins.carlostravels.domain.ReceiptProposal
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.receipts.AiReceiptReader
import com.cortins.carlostravels.receipts.ModelDownload
import com.cortins.carlostravels.receipts.ModelStatus
import com.cortins.carlostravels.receipts.ReadResult
import com.cortins.carlostravels.receipts.ReceiptProcessor
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReceiptProcessorTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val db = testDatabase()
    private var now = 1L
    private val repository = TripRepository(db, "me") { now++ }

    private class FakeReader(var answer: suspend (File) -> ReadResult) : AiReceiptReader {
        var model = ModelStatus.AVAILABLE
        val read = mutableListOf<String>()
        override suspend fun status() = model
        override fun download() = emptyFlow<ModelDownload>()
        override suspend fun read(image: File, baseCurrency: String, categories: CategorySet): ReadResult {
            read += image.name
            return answer(image)
        }
    }

    private val reader = FakeReader { ReadResult.Read(ReceiptProposal("Bar", amountMinor = 100)) }
    private val processor = ReceiptProcessor(repository, reader, { File(folder.root, "$it.jpg") }) { now++ }

    @Before
    fun trip() = runBlocking {
        repository.put(EntityType.TRIP, "t", "t", Trip("x", "2026-10-09", "2026-10-09", "EUR"))
    }

    @After
    fun close() = db.close()

    private suspend fun ticket(id: String, createdAt: Long, photo: Boolean = true) {
        if (photo) File(folder.root, "m-$id.jpg").writeText("x")
        repository.put(EntityType.RECEIPT, "t", id, Receipt("m-$id", "a", createdAt, "2026-10-09"))
    }

    private suspend fun state() = repository.tripStateNow("t")!!

    @Test
    fun `reads the queue one at a time, oldest first`() = runBlocking {
        ticket("b", 2)
        ticket("a", 1)
        ticket("missing", 0, photo = false)
        processor.drain()
        assertEquals(listOf("m-a.jpg", "m-b.jpg"), reader.read)
        val states = state().pending.associate { it.receipt.id to it.state }
        assertEquals(PendingReceipt.State.READY, states["a"])
        assertEquals(PendingReceipt.State.WAITING, states["missing"])
        assertTrue(state().expenses.isEmpty())
    }

    @Test
    fun `does nothing without the model`() = runBlocking {
        ticket("a", 1)
        reader.model = ModelStatus.DOWNLOADABLE
        processor.drain()
        assertTrue(reader.read.isEmpty())
        assertTrue(state().readings.isEmpty())
    }

    @Test
    fun `a failing ticket is tried once per session and twice in total`() = runBlocking {
        ticket("a", 1)
        reader.answer = { ReadResult.Failed() }
        repeat(4) {
            // A new session is a new processor on the same data.
            val session = ReceiptProcessor(repository, reader, { File(folder.root, "$it.jpg") }) { now++ }
            session.drain()
            session.drain()
        }
        assertEquals(2, reader.read.size)
        assertEquals(listOf(false, false), state().readings.map { it.value.ok })
        assertEquals(PendingReceipt.State.FAILED, state().pending.single().state)
    }

    @Test
    fun `a busy model does not count as an attempt`() = runBlocking {
        ticket("a", 1)
        reader.answer = { ReadResult.Deferred() }
        processor.drain()
        assertTrue(state().readings.isEmpty())
    }

    @Test
    fun `going to the background cancels without recording anything`() = runBlocking {
        ticket("a", 1)
        val started = CompletableDeferred<Unit>()
        reader.answer = {
            started.complete(Unit)
            CompletableDeferred<ReadResult>().await()
        }
        val job = launch { processor.run() }
        started.await()
        job.cancelAndJoin()
        assertTrue(state().readings.isEmpty())
    }
}
