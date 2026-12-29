package com.cortins.carlostravels.receipts

import com.cortins.carlostravels.data.TripRepository
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.PendingReceipt
import com.cortins.carlostravels.domain.ReceiptProposal
import com.cortins.carlostravels.domain.ReceiptReading
import com.cortins.carlostravels.domain.Receipts
import com.cortins.carlostravels.domain.TripState
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate

fun readingOf(
    receiptId: String,
    deviceId: String,
    readAt: Long,
    ok: Boolean,
    proposal: ReceiptProposal?,
) = ReceiptReading(
    receiptId = receiptId,
    readerDeviceId = deviceId,
    readAt = readAt,
    ok = ok,
    merchant = proposal?.merchant,
    date = proposal?.date,
    amountMinor = proposal?.amountMinor,
    currency = proposal?.currency,
    category = proposal?.category,
    suggestedCategory = proposal?.suggestedCategory,
    items = proposal?.items?.ifEmpty { null },
)

/**
 * Reads other people's pending tickets, one at a time, while the app is in the foreground:
 * the caller runs [run] in a scope that is cancelled when the app leaves the screen.
 */
class ReceiptProcessor(
    private val repository: TripRepository,
    private val reader: AiReceiptReader,
    private val imageFile: (String) -> File,
    private val onNote: (String, ReadResult) -> Unit = { _, _ -> },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val attempted: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val modelChanged = MutableStateFlow(0)

    /** Call when the model finishes downloading. */
    fun wake() {
        modelChanged.value++
    }

    /** Keeps this session from retrying a ticket that was just tried elsewhere in the app. */
    fun markAttempted(receiptId: String) {
        attempted += receiptId
    }

    /** Undoes [markAttempted] when the ticket was not actually read. */
    fun unmarkAttempted(receiptId: String) {
        attempted -= receiptId
        wake()
    }

    suspend fun run() {
        attempted.clear()
        combine(repository.changes(), modelChanged) { a, b -> a to b }
            .conflate()
            .collect { drain() }
    }

    /** Processes the queue until nothing is left to try. */
    suspend fun drain() {
        while (true) {
            currentCoroutineContext().ensureActive()
            val (state, item) = next() ?: return
            if (reader.status() != ModelStatus.AVAILABLE) return
            val image = imageFile(item.receipt.value.mediaId)
            val result = reader.read(image, state.trip.value.baseCurrency, state.categories)
            currentCoroutineContext().ensureActive()
            if (result is ReadResult.Deferred) return
            attempted += item.receipt.id
            val proposal = when (result) {
                is ReadResult.Read -> result.proposal
                is ReadResult.Failed -> result.partial
                is ReadResult.Deferred -> null
            }
            val ok = result is ReadResult.Read && result.proposal.ok
            onNote(item.receipt.id, result)
            val readingId = newId()
            val reading = readingOf(item.receipt.id, repository.deviceId, now(), ok, proposal)
            repository.put(EntityType.RECEIPT_READING, state.trip.id, readingId, reading)
            if (!ok) continue
            // The lines come second and are added to the same reading, so the total never waits.
            val lines = reader.linesOf(image, proposal?.currency ?: state.trip.value.baseCurrency, state.categories)
            if (lines.isNotEmpty()) {
                repository.put(EntityType.RECEIPT_READING, state.trip.id, readingId, reading.copy(items = lines))
            }
        }
    }

    private suspend fun next(): Pair<TripState, PendingReceipt>? {
        for (trip in repository.tripList()) {
            val state = repository.tripStateNow(trip.id) ?: continue
            // A ticket whose photo has not arrived yet is not an attempt: leave it for later.
            val present = state.pending.filter { imageFile(it.receipt.value.mediaId).exists() }
            val item = Receipts.nextToRead(present, state.readings, repository.deviceId, attempted)
            if (item != null) return state to item
        }
        return null
    }
}
