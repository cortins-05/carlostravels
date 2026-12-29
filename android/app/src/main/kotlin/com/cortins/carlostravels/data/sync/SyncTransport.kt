package com.cortins.carlostravels.data.sync

import java.io.File

/** A batch file as listed by the mailbox. */
data class BatchRef(val tripId: String, val deviceId: String, val seq: Long) {
    val name: String get() = "$deviceId-${seq.toString().padStart(8, '0')}.json"
}

/** Batches that arrived after a cursor, each with its exact text. */
data class Pull(val batches: List<Pair<BatchRef, String>>, val cursor: String, val more: Boolean)

/** How much of the destination is used; [total] is null when it has no limit of its own. */
data class Space(val used: Long, val total: Long?)

/** The mailbox shared by all phones: Google Drive or the family's own server. */
interface SyncTransport {
    /** The largest batch the mailbox takes, in bytes. */
    suspend fun maxBatchBytes(): Long = DEFAULT_MAX_BATCH

    /**
     * Identity of what the mailbox holds; it changes when what was uploaded may be gone. [known]
     * is the value seen last. Null when the mailbox cannot tell.
     */
    suspend fun history(known: String?): String? = null

    /** Incremental read in arrival order, or null when the mailbox can only list. */
    suspend fun pull(cursor: String): Pull? = null

    suspend fun space(): Space? = null

    suspend fun trips(): List<String>

    suspend fun batches(tripId: String): List<BatchRef>

    suspend fun readBatch(ref: BatchRef): String

    /** Batches are immutable: a device never writes the same [ref] twice. */
    suspend fun writeBatch(ref: BatchRef, content: String)

    suspend fun hasMedia(tripId: String, mediaId: String): Boolean

    suspend fun writeMedia(tripId: String, mediaId: String, source: File)

    /** Returns false when the file is not in the mailbox yet. */
    suspend fun readMedia(tripId: String, mediaId: String, target: File): Boolean

    suspend fun hasOriginal(tripId: String, mediaId: String, ext: String): Boolean

    suspend fun writeOriginal(tripId: String, mediaId: String, ext: String, source: File)

    /** Returns false when the original has not been uploaded yet. */
    suspend fun readOriginal(tripId: String, mediaId: String, ext: String, target: File): Boolean
}

private const val DEFAULT_MAX_BATCH = 4L * 1024 * 1024
