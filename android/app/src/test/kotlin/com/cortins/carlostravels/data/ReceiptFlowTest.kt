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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReceiptFlowTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val db = testDatabase()
    private var now = 1L
    private val repository = TripRepository(db, "me") { now++ }
    private var model = ModelStatus.AVAILABLE
    private var answer: suspend () -> ReadResult = { ReadResult.Read(ReceiptProposal(amountMinor = 100)) }
    private var reads = 0
    private val reader = object : AiReceiptReader {
        override suspend fun status() = model
        override fun download() = emptyFlow<ModelDownload>()
        override suspend fun read(image: File, baseCurrency: String, categories: CategorySet): ReadResult {
            reads++
            return answer()
        }
    }
    private val processor = ReceiptProcessor(repository, reader, { File(folder.root, "$it.jpg") }) { now++ }

    @After
    fun close() = db.close()

    private suspend fun ticket() {
        repository.put(EntityType.TRIP, "t", "t", Trip("x", "2026-10-09", "2026-10-09", "EUR"))
        File(folder.root, "m.jpg").writeText("x")
        repository.put(EntityType.RECEIPT, "t", "r", Receipt("m", "a", 1, "2026-10-09"))
    }

    private suspend fun until(condition: suspend () -> Boolean) = withTimeout(10_000) {
        while (!condition()) delay(10)
    }

    @Test
    fun `a model that finishes downloading picks up the waiting ticket`() = runBlocking {
        ticket()
        model = ModelStatus.DOWNLOADING
        val job = launch { processor.run() }
        delay(100)
        assertEquals(0, reads)
        model = ModelStatus.AVAILABLE
        processor.wake()
        until { repository.tripStateNow("t")!!.readings.size == 1 }
        job.cancelAndJoin()
        assertEquals(1, reads)
    }

    @Test
    fun `a ticket discarded while it is being read never comes back`() = runBlocking {
        ticket()
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<ReadResult>()
        answer = { started.complete(Unit); result.await() }
        val job = launch { processor.drain() }
        started.await()
        repository.delete(EntityType.RECEIPT, "t", "r")
        result.complete(ReadResult.Read(ReceiptProposal(amountMinor = 100)))
        job.join()
        val state = repository.tripStateNow("t")!!
        assertTrue(state.pending.isEmpty())
        assertEquals(0L, state.totals.totalMinor)
        assertEquals(1, reads)
    }

    @Test
    fun `tickets of a deleted trip are not read`() = runBlocking {
        ticket()
        repository.delete(EntityType.TRIP, "t", "t")
        processor.drain()
        assertEquals(0, reads)
    }

    @Test
    fun `an answer without the total is a failed attempt`() = runBlocking {
        ticket()
        answer = { ReadResult.Read(ReceiptProposal(merchant = "Bar")) }
        processor.drain()
        val state = repository.tripStateNow("t")!!
        assertEquals(PendingReceipt.State.FAILED, state.pending.single().state)
        assertEquals(1, reads)
    }
}
