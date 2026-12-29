package com.cortins.carlostravels.receipts

import com.cortins.carlostravels.domain.ReceiptProposal
import java.io.File
import kotlinx.coroutines.flow.Flow

sealed interface ReadResult {
    data class Read(val proposal: ReceiptProposal) : ReadResult

    /** The reader looked at the ticket and could not make it out. Counts as an attempt. */
    data class Failed(val partial: ReceiptProposal? = null) : ReadResult

    /** Busy, in the background or out of quota: try again later. Does not count. */
    data object Deferred : ReadResult
}

interface ReceiptReader {
    suspend fun read(image: File, baseCurrency: String): ReadResult
}

enum class ModelStatus { AVAILABLE, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE }

/** A reader good enough to publish readings for the rest of the group. */
interface AiReceiptReader : ReceiptReader {
    suspend fun status(): ModelStatus

    /** Downloads the model, emitting the bytes received so far; fails with an exception. */
    fun download(): Flow<Long>
}
