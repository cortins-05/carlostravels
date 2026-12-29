package com.cortins.carlostravels.data.sync

import java.io.File

/** A batch file as listed by the mailbox. */
data class BatchRef(val tripId: String, val deviceId: String, val seq: Long) {
    val name: String get() = "$deviceId-${seq.toString().padStart(8, '0')}.json"
}

/** The mailbox shared by all phones. Google Drive will implement this. */
interface SyncTransport {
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
