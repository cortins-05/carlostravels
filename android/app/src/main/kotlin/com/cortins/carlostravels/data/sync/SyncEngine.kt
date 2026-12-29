package com.cortins.carlostravels.data.sync

import com.cortins.carlostravels.data.TripRepository
import com.cortins.carlostravels.data.media.ImageStore
import com.cortins.carlostravels.domain.Batch
import com.cortins.carlostravels.domain.BatchDecodeResult
import com.cortins.carlostravels.domain.EventCodec
import com.cortins.carlostravels.domain.OriginalFile
import java.io.File
import java.io.RandomAccessFile
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class SyncReport(
    val sentEvents: Int,
    val receivedBatches: Int,
    /** True when some batch was written by a newer version of the app. */
    val needsUpdate: Boolean,
)

class SyncEngine(
    private val repository: TripRepository,
    private val transport: SyncTransport,
    private val mediaFile: (String) -> File,
    private val originalFile: (mediaId: String, ext: String) -> File,
) {
    /** Originals go last, and only when [originals] allows it (by default, on Wi-Fi). */
    suspend fun sync(originals: Boolean = false): SyncReport {
        val sent = push()
        var received = 0
        var needsUpdate = false
        for (tripId in transport.trips()) {
            for (ref in transport.batches(tripId).sortedBy { it.name }) {
                if (ref.deviceId == repository.deviceId) continue
                val key = "applied:$tripId/${ref.name}"
                if (repository.meta(key) != null) continue
                when (val result = EventCodec.decodeBatch(transport.readBatch(ref))) {
                    // Events from the future keep the batch unmarked: it is read again later.
                    is BatchDecodeResult.Ok -> if (repository.applyRemote(result.batch.events) == 0) {
                        repository.setMeta(key, "1")
                        received++
                    }
                    // Left unmarked so that an updated app applies it later.
                    is BatchDecodeResult.NeedsUpdate -> needsUpdate = true
                    BatchDecodeResult.Invalid -> Unit
                }
            }
        }
        downloadMissingMedia()
        if (originals) uploadOriginals()
        return SyncReport(sent, received, needsUpdate)
    }

    private suspend fun push(): Int {
        var sent = 0
        for ((tripId, events) in repository.outbox().groupBy { it.tripId }) {
            // Media first: whoever reads the batch should find the files.
            for (event in events) {
                val mediaId = (event.data["mediaId"] as? JsonPrimitive)?.contentOrNull ?: continue
                val file = mediaFile(mediaId)
                if (file.exists() && !transport.hasMedia(tripId, mediaId)) {
                    transport.writeMedia(tripId, mediaId, file)
                }
            }
            // The sequence number is taken before uploading, so a retry never reuses a name.
            val seq = (repository.meta(SEQ)?.toLong() ?: 0L) + 1
            repository.setMeta(SEQ, seq.toString())
            val batch = Batch(EventCodec.VERSION, repository.deviceId, seq, events)
            transport.writeBatch(BatchRef(tripId, repository.deviceId, seq), EventCodec.encodeBatch(batch))
            repository.markSent(events.map { it.id })
            sent += events.size
        }
        return sent
    }

    private suspend fun downloadMissingMedia() {
        for (trip in repository.tripList()) {
            val state = repository.tripStateNow(trip.id) ?: continue
            val wanted = state.photos.map { it.value.mediaId } + state.receipts.map { it.value.mediaId }
            for (mediaId in wanted) {
                val file = mediaFile(mediaId)
                if (file.exists()) continue
                file.parentFile?.mkdirs()
                // Only a whole picture ever appears under its final name.
                val part = File(file.path + ".part")
                try {
                    if (transport.readMedia(trip.id, mediaId, part) && looksWhole(part)) part.renameTo(file)
                } finally {
                    part.delete()
                }
            }
        }
    }

    /**
     * The mailbox has no digest of reduced pictures. They are JPEG, so one that starts as such
     * but lacks the closing marker was cut; an empty file is never a picture.
     */
    private fun looksWhole(file: File): Boolean {
        if (file.length() == 0L) return false
        if (file.length() < 2) return true
        RandomAccessFile(file, "r").use {
            if (it.read() != 0xFF || it.read() != 0xD8) return true
            it.seek(file.length() - 2)
            return it.read() == 0xFF && it.read() == 0xD9
        }
    }

    private suspend fun uploadOriginals() {
        for (trip in repository.tripList()) {
            val state = repository.tripStateNow(trip.id) ?: continue
            for (photo in state.photos) {
                val original = photo.value.original ?: continue
                val file = originalFile(photo.value.mediaId, original.ext)
                if (file.exists() && !transport.hasOriginal(trip.id, photo.value.mediaId, original.ext)) {
                    transport.writeOriginal(trip.id, photo.value.mediaId, original.ext, file)
                }
            }
        }
    }

    /**
     * Downloads one original on demand. It is only kept when size and hash match what the author
     * recorded; false means it is not available.
     */
    suspend fun fetchOriginal(tripId: String, mediaId: String, original: OriginalFile): Boolean {
        val target = originalFile(mediaId, original.ext)
        if (target.exists()) return true
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        try {
            if (!transport.readOriginal(tripId, mediaId, original.ext, part)) return false
            if (part.length() != original.bytes || ImageStore.sha256(part) != original.sha256) return false
            return part.renameTo(target)
        } finally {
            part.delete()
        }
    }

    private companion object {
        const val SEQ = "batchSeq"
    }
}
