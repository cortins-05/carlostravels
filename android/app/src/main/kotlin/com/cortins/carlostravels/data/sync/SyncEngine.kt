package com.cortins.carlostravels.data.sync

import com.cortins.carlostravels.data.TripRepository
import com.cortins.carlostravels.data.media.ImageStore
import com.cortins.carlostravels.domain.Batch
import com.cortins.carlostravels.domain.BatchDecodeResult
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Event
import com.cortins.carlostravels.domain.EventCodec
import com.cortins.carlostravels.domain.OriginalFile
import com.cortins.carlostravels.domain.TripState
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class SyncReport(
    val sentEvents: Int,
    val receivedBatches: Int,
    /** True when some batch was written by a newer version of the app. */
    val needsUpdate: Boolean,
    /** A file that could not be sent while the rest went through. */
    val problem: Problem? = null,
)

/** What of this phone belongs to one mailbox. Nothing else is sent there or taken from it. */
interface TripScope {
    /** Before every note this mailbox leaves in the database. */
    val namespace: String

    fun owns(tripId: String): Boolean

    /** Whether a change arriving from this mailbox about this trip may be applied. */
    suspend fun accept(tripId: String): Boolean
}

/** For a phone with a single mailbox. */
object WholePhone : TripScope {
    override val namespace = ""

    override fun owns(tripId: String) = true

    override suspend fun accept(tripId: String) = true
}

/**
 * One device's side of the mailbox. Every step is recorded only once the mailbox has confirmed
 * it, so a run cut at any point is simply run again.
 *
 * [destination] names where the mailbox is. When it changes, or the mailbox says it lost its
 * history, everything held on this phone is uploaded again.
 */
class SyncEngine(
    private val repository: TripRepository,
    private val transport: SyncTransport,
    private val mediaFile: (String) -> File,
    private val originalFile: (mediaId: String, ext: String) -> File,
    private val destination: String = "",
    private val tracker: SyncTracker = SyncTracker(),
    private val scope: TripScope = WholePhone,
) {
    /** Takes note of a new destination. Needs no network. */
    suspend fun prepare() {
        if (destination.isEmpty() || meta(DESTINATION) == destination) return
        forgetUploads()
        setMeta(HISTORY, "")
        setMeta(DESTINATION, destination)
    }

    /** Originals go last, and only when [originals] allows it (by default, on Wi-Fi). */
    suspend fun sync(originals: Boolean = false): SyncReport {
        prepare()
        val known = meta(HISTORY)?.takeIf { it.isNotEmpty() }
        val history = transport.history(known)
        if (history != null && history != known) {
            if (known != null) forgetUploads()
            setMeta(HISTORY, history)
        }
        return try {
            run(originals)
        } catch (_: CursorReset) {
            forgetUploads()
            run(originals)
        }
    }

    private suspend fun meta(name: String) = repository.meta(scope.namespace + name)

    private suspend fun setMeta(name: String, value: String) = repository.setMeta(scope.namespace + name, value)

    private suspend fun forgetUploads() {
        repository.requeue(repository.knownTripIds().filter(scope::owns))
        // Markers carry the epoch, so the old ones simply stop counting.
        setMeta(EPOCH, (epoch() + 1).toString())
        setMeta(CURSOR, "")
    }

    private suspend fun epoch(): Int = meta(EPOCH)?.toInt() ?: 0

    private suspend fun prefix(): String = epoch().let { if (it == 0) "" else "$it:" }

    private suspend fun outbox(): List<Event> = repository.outbox().filter { scope.owns(it.tripId) }

    private suspend fun trips() = repository.tripList().filter { scope.owns(it.id) }

    /**
     * Pictures of trips outside this mailbox. A change that names one of them does not make it
     * travel here, nor lets anything from here take its place.
     */
    private suspend fun foreignMedia(): Set<String> {
        val foreign = HashSet<String>()
        for (trip in repository.tripList()) {
            if (scope.owns(trip.id)) continue
            val state = repository.tripStateNow(trip.id) ?: continue
            state.photos.forEach { foreign += it.value.mediaId }
            state.receipts.forEach { foreign += it.value.mediaId }
        }
        return foreign
    }

    /** The trips of this mailbox with the pictures and tickets that may travel through it. */
    private suspend fun states(): List<TripState> {
        val foreign = foreignMedia()
        return trips().mapNotNull { trip ->
            val state = repository.tripStateNow(trip.id) ?: return@mapNotNull null
            state.copy(
                photos = state.photos.filter { it.value.mediaId !in foreign },
                receipts = state.receipts.filter { it.value.mediaId !in foreign },
            )
        }
    }

    private suspend fun run(originals: Boolean): SyncReport {
        val prefix = prefix()
        tracker.include(remaining())
        val (sent, tooLarge) = push(prefix)
        var received = 0
        var needsUpdate = false
        var early = false

        /** False when the batch has to be offered again later. */
        suspend fun take(ref: BatchRef, read: suspend () -> String): Boolean {
            val key = appliedKey(prefix, ref)
            if (repository.meta(key) != null) return true
            return when (val result = EventCodec.decodeBatch(read())) {
                // Events from the future keep the batch unmarked: it is read again later.
                is BatchDecodeResult.Ok -> (repository.applyRemote(result.batch.events.filter { scope.accept(it.tripId) }, scope::owns) == 0).also {
                    if (!it) early = true
                    if (it) {
                        repository.setMeta(key, "1")
                        received++
                    }
                }
                // Left unmarked so that an updated app applies it later.
                is BatchDecodeResult.NeedsUpdate -> {
                    needsUpdate = true
                    false
                }
                BatchDecodeResult.Invalid -> true
            }
        }

        var page = transport.pull(meta(CURSOR).orEmpty())
        if (page == null) {
            // A folder of a trip from somewhere else is not even read.
            for (tripId in transport.trips().filter { scope.accept(it) }) {
                for (ref in transport.batches(tripId).sortedBy { it.name }) {
                    take(ref) { transport.readBatch(ref) }
                }
            }
        } else {
            var complete = true
            while (page != null) {
                for ((ref, content) in page.batches) if (!take(ref) { content }) complete = false
                // Never moved past a batch that still has to be read.
                if (complete) setMeta(CURSOR, page.cursor)
                page = if (page.more) transport.pull(page.cursor) else null
            }
        }

        // Now that the news are in, it is known what has to come down.
        tracker.include(remaining())
        downloadMissingMedia(prefix)
        uploadMedia(prefix)
        val problem = (if (originals) uploadOriginals(prefix) else null) ?: tooLarge ?: Problem.CLOCK.takeIf { early }
        return SyncReport(sent, received, needsUpdate, problem)
    }

    private suspend fun push(prefix: String): Pair<Int, Problem?> {
        var sent = 0
        var problem: Problem? = null
        val limit = transport.maxBatchBytes()
        val foreign = foreignMedia()
        for ((tripId, events) in outbox().groupBy { it.tripId }) {
            val (chunks, oversized) = chunks(events, limit)
            if (oversized) problem = Problem.TOO_LARGE
            for (chunk in chunks) {
                // Media first: whoever reads the batch should find the files.
                for (event in chunk) {
                    val mediaId = (event.data["mediaId"] as? JsonPrimitive)?.contentOrNull ?: continue
                    if (mediaId !in foreign) sendMedia(prefix, tripId, mediaId)
                }
                val ref = writeBatch(tripId, chunk)
                // Our own batches are never read back.
                repository.setMeta(appliedKey(prefix, ref), "1")
                repository.markSent(chunk.map { it.id })
                sent += chunk.size
                for (event in chunk) tracker.done(true, Load.CHANGES, changeKey(event))
            }
        }
        return sent to problem
    }

    /** Groups that fit in a batch. An event too large on its own stays queued and is reported. */
    private fun chunks(events: List<Event>, limit: Long): Pair<List<List<Event>>, Boolean> {
        val room = limit - ENVELOPE_BYTES
        val result = mutableListOf<MutableList<Event>>()
        var size = 0L
        var oversized = false
        for (event in events) {
            val bytes = EventCodec.json.encodeToString(Event.serializer(), event).toByteArray().size + 1L
            if (bytes > room) {
                oversized = true
                continue
            }
            if (result.isEmpty() || size + bytes > room) {
                result += mutableListOf<Event>()
                size = 0
            }
            result.last() += event
            size += bytes
        }
        return result to oversized
    }

    private suspend fun writeBatch(tripId: String, events: List<Event>): BatchRef {
        var seq = (repository.meta(SEQ)?.toLong() ?: 0L) + 1
        var attempt = 0
        while (true) {
            // The sequence number is taken before uploading, so a retry never reuses a name.
            repository.setMeta(SEQ, seq.toString())
            val ref = BatchRef(tripId, repository.deviceId, seq)
            val batch = Batch(EventCodec.VERSION, repository.deviceId, seq, events)
            try {
                transport.writeBatch(ref, EventCodec.encodeBatch(batch))
                return ref
            } catch (e: SyncException) {
                // The number is taken: this phone lost its count (its database was replaced).
                if (e.problem != Problem.CONFLICT || ++attempt > 60) throw e
                seq += attempt * attempt
            }
        }
    }

    private suspend fun sendMedia(prefix: String, tripId: String, mediaId: String) {
        val key = mediaKey(prefix, tripId, mediaId)
        val file = mediaFile(mediaId)
        if (repository.meta(key) != null || !file.exists()) return
        val item = "$tripId/$mediaId"
        tracker.include(listOf(Item(true, Load.PHOTOS, item, file.length())))
        withContext(SentBytes { tracker.sent(Load.PHOTOS, item, it) }) {
            if (!transport.hasMedia(tripId, mediaId)) transport.writeMedia(tripId, mediaId, file)
        }
        repository.setMeta(key, "1")
        tracker.done(true, Load.PHOTOS, item)
    }

    /** Pictures the mailbox does not have yet although no event is waiting for them. */
    private suspend fun uploadMedia(prefix: String) {
        for (state in states()) {
            for (mediaId in state.photos.map { it.value.mediaId } + state.receipts.map { it.value.mediaId }) {
                sendMedia(prefix, state.trip.id, mediaId)
            }
        }
    }

    private suspend fun downloadMissingMedia(prefix: String) {
        for (state in states()) {
            val trip = state.trip
            val wanted = state.photos.map { it.value.mediaId } + state.receipts.map { it.value.mediaId }
            for (mediaId in wanted) {
                val file = mediaFile(mediaId)
                if (file.exists()) continue
                file.parentFile?.mkdirs()
                // Only a whole picture ever appears under its final name.
                val part = File(file.path + ".part")
                try {
                    if (transport.readMedia(trip.id, mediaId, part) && looksWhole(part) && part.renameTo(file)) {
                        repository.setMeta(mediaKey(prefix, trip.id, mediaId), "1")
                        tracker.done(false, Load.PHOTOS, "${trip.id}/$mediaId")
                    }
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

    private suspend fun uploadOriginals(prefix: String): Problem? {
        var problem: Problem? = null
        for (state in states()) {
            val trip = state.trip
            for (photo in state.photos) {
                val original = photo.value.original ?: continue
                val mediaId = photo.value.mediaId
                val key = originalKey(prefix, trip.id, mediaId)
                val file = originalFile(mediaId, original.ext)
                if (repository.meta(key) != null || !file.exists()) continue
                try {
                    val item = "${trip.id}/$mediaId"
                    tracker.include(listOf(Item(true, Load.ORIGINALS, item, file.length())))
                    withContext(SentBytes { tracker.sent(Load.ORIGINALS, item, it) }) {
                        if (!transport.hasOriginal(trip.id, mediaId, original.ext)) {
                            transport.writeOriginal(trip.id, mediaId, original.ext, file)
                        }
                    }
                    repository.setMeta(key, "1")
                    tracker.done(true, Load.ORIGINALS, item)
                } catch (e: SyncException) {
                    when (e.problem) {
                        // One file that cannot go must not hold back the others.
                        Problem.CONFLICT, Problem.TOO_LARGE, Problem.CORRUPT -> problem = e.problem
                        Problem.WAITING_WIFI -> return problem
                        else -> throw e
                    }
                }
            }
        }
        return problem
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
            if (!part.renameTo(target)) return false
            // It came from there, so it is there.
            repository.setMeta(originalKey(prefix(), tripId, mediaId), "1")
            return true
        } finally {
            part.delete()
        }
    }

    /**
     * What this phone has that the mailbox has not confirmed: things changed, plus originals
     * whose photo is not among them. Needs no network; call [prepare] first.
     */
    suspend fun pending(): Int {
        val prefix = prefix()
        // An entity is its trip, type and id: the built in categories repeat ids in every trip.
        val things = outbox().mapTo(mutableSetOf()) { Triple(it.tripId, it.entity, it.entityId) }
        var count = things.size
        for (state in states()) {
            val trip = state.trip
            for (photo in state.photos) {
                val original = photo.value.original ?: continue
                val mediaId = photo.value.mediaId
                if (Triple(trip.id, EntityType.PHOTO, photo.id) !in things && repository.meta(originalKey(prefix, trip.id, mediaId)) == null &&
                    originalFile(mediaId, original.ext).exists()
                ) {
                    count++
                }
            }
        }
        return count
    }

    /** Everything known to be still to travel, both ways. Needs no network; call [prepare] first. */
    suspend fun remaining(): List<Item> {
        val prefix = prefix()
        val items = outbox().map { Item(true, Load.CHANGES, changeKey(it)) }.distinct().toMutableList()
        for (state in states()) {
            val trip = state.trip
            for (mediaId in state.photos.map { it.value.mediaId } + state.receipts.map { it.value.mediaId }) {
                val file = mediaFile(mediaId)
                val item = "${trip.id}/$mediaId"
                if (!file.exists()) {
                    items += Item(false, Load.PHOTOS, item)
                } else if (repository.meta(mediaKey(prefix, trip.id, mediaId)) == null) {
                    items += Item(true, Load.PHOTOS, item, file.length())
                }
            }
            for (photo in state.photos) {
                val original = photo.value.original ?: continue
                val file = originalFile(photo.value.mediaId, original.ext)
                if (file.exists() && repository.meta(originalKey(prefix, trip.id, photo.value.mediaId)) == null) {
                    items += Item(true, Load.ORIGINALS, "${trip.id}/${photo.value.mediaId}", file.length())
                }
            }
        }
        return items
    }

    private fun changeKey(event: Event) = "${event.tripId}/${event.entity}/${event.entityId}"

    private fun appliedKey(prefix: String, ref: BatchRef) = "${scope.namespace}applied:$prefix${ref.tripId}/${ref.name}"

    private fun mediaKey(prefix: String, tripId: String, mediaId: String) =
        "${scope.namespace}up:${prefix}m:$tripId/$mediaId"

    private fun originalKey(prefix: String, tripId: String, mediaId: String) =
        "${scope.namespace}up:${prefix}o:$tripId/$mediaId"

    private companion object {
        const val SEQ = "batchSeq"
        const val EPOCH = "syncEpoch"
        const val HISTORY = "syncHistory"
        const val CURSOR = "syncCursor"
        const val DESTINATION = "syncDestination"

        /** Room for the batch around its events. */
        const val ENVELOPE_BYTES = 200L
    }
}
