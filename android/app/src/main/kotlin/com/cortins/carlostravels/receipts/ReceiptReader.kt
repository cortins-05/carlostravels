package com.cortins.carlostravels.receipts

import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.ReceiptItem
import com.cortins.carlostravels.domain.ReceiptProposal
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull

sealed interface ReadResult {
    val note: ReadingNote? get() = null

    data class Read(val proposal: ReceiptProposal, override val note: ReadingNote? = null) : ReadResult

    /** The reader looked at the ticket and could not make it out. Counts as an attempt. */
    data class Failed(val partial: ReceiptProposal? = null, override val note: ReadingNote? = null) : ReadResult

    /** Busy, in the background or out of quota: try again later. Does not count. */
    data class Deferred(override val note: ReadingNote? = null) : ReadResult
}

interface ReceiptReader {
    /** [categories] are the ones of the trip, for a reader that can choose among them. */
    suspend fun read(image: File, baseCurrency: String, categories: CategorySet): ReadResult
}

enum class ModelStatus { AVAILABLE, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE }

/** A reader good enough to publish readings for the rest of the group. */
interface AiReceiptReader : ReceiptReader {
    suspend fun status(): ModelStatus

    /** Downloads the model, emitting the bytes received so far; fails with an exception. */
    fun download(): Flow<Long>

    /**
     * The lines of a ticket whose total has already been read, as a request of its own: whatever
     * happens here, the main fields are safe. Call it through [linesOf].
     */
    suspend fun readItems(image: File, currency: String, categories: CategorySet): List<ReceiptItem> =
        emptyList()
}

/** How long to wait for the lines before giving up on them. */
const val LINES_TIMEOUT = 90_000L

/** The lines of a ticket, or an empty list when they cannot be had for any reason. */
suspend fun AiReceiptReader.linesOf(image: File, currency: String, categories: CategorySet): List<ReceiptItem> = try {
    withTimeoutOrNull(LINES_TIMEOUT) { readItems(image, currency, categories) }.orEmpty()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    emptyList()
}
