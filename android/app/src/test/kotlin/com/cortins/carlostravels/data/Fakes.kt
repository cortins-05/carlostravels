package com.cortins.carlostravels.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.db.AppDatabase
import com.cortins.carlostravels.data.sync.BatchRef
import com.cortins.carlostravels.data.sync.SyncTransport
import java.io.File

fun testDatabase(): AppDatabase =
    Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), AppDatabase::class.java)
        .allowMainThreadQueries()
        .build()

/** A mailbox in memory. */
class InMemoryTransport : SyncTransport {
    val batches = linkedMapOf<BatchRef, String>()
    private val media = mutableMapOf<String, ByteArray>()
    val originals = mutableMapOf<String, ByteArray>()

    /** Batches that exist but are not visible yet, as happens with Drive. */
    val hidden = mutableSetOf<BatchRef>()

    override suspend fun trips() = batches.keys.map { it.tripId }.distinct()

    override suspend fun batches(tripId: String) =
        batches.keys.filter { it.tripId == tripId && it !in hidden }

    override suspend fun readBatch(ref: BatchRef) = batches.getValue(ref)

    override suspend fun writeBatch(ref: BatchRef, content: String) {
        check(ref !in batches) { "Batches are immutable" }
        batches[ref] = content
    }

    override suspend fun hasMedia(tripId: String, mediaId: String) = "$tripId/$mediaId" in media

    override suspend fun writeMedia(tripId: String, mediaId: String, source: File) {
        media["$tripId/$mediaId"] = source.readBytes()
    }

    override suspend fun readMedia(tripId: String, mediaId: String, target: File): Boolean {
        val bytes = media["$tripId/$mediaId"] ?: return false
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)
        return true
    }

    override suspend fun hasOriginal(tripId: String, mediaId: String, ext: String) = "$tripId/$mediaId.$ext" in originals

    override suspend fun writeOriginal(tripId: String, mediaId: String, ext: String, source: File) {
        originals["$tripId/$mediaId.$ext"] = source.readBytes()
    }

    override suspend fun readOriginal(tripId: String, mediaId: String, ext: String, target: File): Boolean {
        val bytes = originals["$tripId/$mediaId.$ext"] ?: return false
        target.writeBytes(bytes)
        return true
    }
}
