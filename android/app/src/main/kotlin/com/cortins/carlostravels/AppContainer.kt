package com.cortins.carlostravels

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import androidx.room.Room
import com.cortins.carlostravels.data.Change
import com.cortins.carlostravels.data.Settings
import com.cortins.carlostravels.data.TripRepository
import com.cortins.carlostravels.data.db.AppDatabase
import com.cortins.carlostravels.data.media.Gallery
import com.cortins.carlostravels.data.media.ImageStore
import com.cortins.carlostravels.data.media.ImportedImage
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Member
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Receipt
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.export.MemoryPdf
import com.cortins.carlostravels.receipts.AiReceiptReader
import com.cortins.carlostravels.receipts.GeminiReceiptReader
import com.cortins.carlostravels.receipts.ModelStatus
import com.cortins.carlostravels.receipts.OcrReceiptReader
import com.cortins.carlostravels.receipts.ReadResult
import com.cortins.carlostravels.receipts.ReceiptProcessor
import com.cortins.carlostravels.receipts.ReceiptReader
import com.cortins.carlostravels.receipts.readingOf
import com.cortins.carlostravels.ui.expenses.ReaderUi
import com.cortins.carlostravels.ui.trips.TripDraft
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Things that happen once and that the screen on display reacts to. */
sealed interface UiEvent {
    class Message(@param:StringRes val text: Int, val args: List<Any> = emptyList()) : UiEvent
    class PhotosFailed(val count: Int) : UiEvent
    class OpenReceipt(val tripId: String, val receiptId: String) : UiEvent
    class Share(val file: File) : UiEvent
}

/** Manual dependency injection: one instance per process. */
class AppContainer(private val context: Context) {
    val settings = Settings(context)
    private val database = Room.databaseBuilder(context, AppDatabase::class.java, "carlos-travels.db").build()
    val repository = TripRepository(database, settings.deviceId)
    val images = ImageStore(context)
    private val gallery = Gallery(context)
    private val aiReader: AiReceiptReader = GeminiReceiptReader()
    val ocrReader: ReceiptReader = OcrReceiptReader()
    val processor = ReceiptProcessor(repository, aiReader, images::file)

    val events = Channel<UiEvent>(Channel.BUFFERED)

    /** Work that must finish even if the screen that started it goes away. */
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, error ->
                Log.e("CarlosTravels", "Background work failed", error)
                events.trySend(UiEvent.PhotosFailed(1))
            },
    )

    private val readerState = MutableStateFlow(ReaderUi())
    val reader: StateFlow<ReaderUi> = readerState
    private val importState = MutableStateFlow<Pair<Int, Int>?>(null)
    val importing: StateFlow<Pair<Int, Int>?> = importState
    private val exportState = MutableStateFlow<Int?>(null)
    val exporting: StateFlow<Int?> = exportState
    private val importQueue = Mutex()
    private var exportJob: Job? = null

    init {
        scope.launch(Dispatchers.IO) { images.cleanUpPartial() }
    }

    private fun message(text: Int, vararg args: Any) {
        events.trySend(UiEvent.Message(text, args.toList()))
    }

    // Family

    private val invitationState = MutableStateFlow<String?>(null)

    /** A link waiting for an answer, exactly as it arrived: scanned, pasted or opened. */
    val invitation: StateFlow<String?> = invitationState

    fun receiveInvitation(link: String) {
        // Anything longer is rejected by the parser anyway; no need to keep it all.
        invitationState.value = link.take(4096)
    }

    fun dismissInvitation() {
        invitationState.value = null
    }

    // Trips

    /** Returns once the trip is stored, so that its screen finds it. */
    suspend fun saveTrip(existing: TripState?, draft: TripDraft): String {
        val tripId = existing?.trip?.id ?: newId()
        val changes = mutableListOf(
            Change.put(
                EntityType.TRIP, tripId, tripId,
                Trip(draft.name, draft.startDate, draft.endDate, draft.baseCurrency, existing?.trip?.value?.closedAt),
            ),
        )
        val kept = mutableSetOf<String>()
        for (member in draft.members) {
            val id = member.id ?: newId()
            kept += id
            if (member.isMe) settings.setMyMember(tripId, id)
            val value = Member(member.name, member.color)
            if (existing?.membersById?.get(id) != value) {
                changes += Change.put(EntityType.MEMBER, tripId, id, value)
            }
        }
        existing?.members?.filter { it.id !in kept && !existing.isMemberInUse(it.id) }?.forEach {
            changes += Change.delete(EntityType.MEMBER, tripId, it.id)
        }
        // In the container's scope: leaving the form must not cancel the write.
        scope.async { repository.write(changes) }.await()
        return tripId
    }

    fun updateTrip(existing: TripState, draft: TripDraft) {
        scope.launch { saveTrip(existing, draft) }
    }

    fun launchWrite(block: suspend TripRepository.() -> Unit) {
        scope.launch { repository.block() }
    }

    fun delete(entity: String, tripId: String, id: String) = launchWrite { delete(entity, tripId, id) }

    // Photos

    private suspend fun recordPhoto(image: ImportedImage, tripId: String, authorId: String, day: String) {
        val info = image.info
        try {
            repository.put(
                EntityType.PHOTO, tripId, newId(),
                Photo(
                    mediaId = image.mediaId,
                    authorId = authorId,
                    takenAt = info.takenAt ?: Dates.onDay(day, System.currentTimeMillis()),
                    day = info.day ?: day,
                    lat = info.lat,
                    lng = info.lng,
                    width = image.width,
                    height = image.height,
                    original = image.original,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A full disk must not leave files without an entry.
            images.discard(image)
            throw e
        }
    }

    fun addPhotos(tripId: String, authorId: String, day: String, uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            importQueue.withLock {
                var failed = 0
                uris.forEachIndexed { index, uri ->
                    importState.value = index + 1 to uris.size
                    try {
                        val image = images.import(uri, keepOriginal = true)
                        if (image == null) failed++ else recordPhoto(image, tripId, authorId, day)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("CarlosTravels", "Cannot add a photo", e)
                        failed++
                    }
                }
                importState.value = null
                if (failed > 0) events.trySend(UiEvent.PhotosFailed(failed))
            }
        }
    }

    /** A shot from the in-app camera also goes to the phone's gallery. */
    fun addCameraPhoto(tripId: String, authorId: String, day: String, shot: File) {
        scope.launch(Dispatchers.IO) {
            // Gallery first: if there is no room for our copies, the shot still exists.
            val inGallery = gallery.save(shot, "CarlosTravels_${System.currentTimeMillis()}.jpg", "image/jpeg")
            val image = images.import("image/jpeg", keepOriginal = true) { shot.inputStream() }
            if (image == null) events.trySend(UiEvent.PhotosFailed(1)) else recordPhoto(image, tripId, authorId, day)
            if (!inGallery) message(R.string.gallery_copy_failed)
            if (inGallery || image != null) shot.delete()
        }
    }

    fun saveOriginal(photo: Photo) {
        val original = photo.original ?: return
        scope.launch {
            val source = images.originalFile(photo.mediaId, original.ext)
            val name = "CarlosTravels_${photo.day}_${photo.mediaId.take(8)}.${original.ext}"
            val saved = source.exists() && gallery.save(source, name, original.mime)
            message(if (saved) R.string.original_saved else R.string.original_save_failed)
        }
    }

    // Tickets

    suspend fun refreshReader() {
        val status = aiReader.status()
        readerState.update { it.copy(status = status) }
    }

    fun downloadModel() {
        if (readerState.value.downloadedBytes != null) return
        readerState.update { it.copy(downloadedBytes = 0) }
        scope.launch {
            try {
                aiReader.download().collect { bytes -> readerState.update { it.copy(downloadedBytes = bytes) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("CarlosTravels", "Model download failed", e)
                message(R.string.model_download_failed)
            } finally {
                readerState.update { it.copy(downloadedBytes = null) }
                refreshReader()
                processor.wake()
            }
        }
    }

    /**
     * Stores the ticket first, so it is never lost, then reads it here when this phone can.
     * Either way the person confirms before an expense exists.
     */
    fun addReceipt(state: TripState, day: String, open: () -> java.io.InputStream?, done: () -> Unit = {}) {
        scope.launch(Dispatchers.IO) {
            val image = images.import(null, keepOriginal = false) { open() ?: throw IOException("Cannot open ticket") }
            done()
            if (image == null) {
                message(R.string.receipt_failed_save)
                return@launch
            }
            val tripId = state.trip.id
            val receiptId = newId()
            processor.markAttempted(receiptId)
            repository.put(
                EntityType.RECEIPT, tripId, receiptId,
                Receipt(image.mediaId, state.myMemberId, System.currentTimeMillis(), day.ifEmpty { LocalDate.now().toString() }),
            )
            refreshReader()
            if (readerState.value.status != ModelStatus.AVAILABLE) {
                message(R.string.receipt_delegated)
                return@launch
            }
            readerState.update { it.copy(reading = receiptId) }
            try {
                val result = aiReader.read(images.file(image.mediaId), state.trip.value.baseCurrency)
                ensureActive()
                val proposal = when (result) {
                    is ReadResult.Read -> result.proposal
                    is ReadResult.Failed -> result.partial
                    ReadResult.Deferred -> null
                }
                if (result != ReadResult.Deferred) {
                    repository.put(
                        EntityType.RECEIPT_READING, tripId, newId(),
                        readingOf(receiptId, repository.deviceId, System.currentTimeMillis(), result is ReadResult.Read, proposal),
                    )
                }
                events.trySend(UiEvent.OpenReceipt(tripId, receiptId))
            } finally {
                readerState.update { it.copy(reading = null) }
            }
        }
    }

    // Memory

    fun export(state: TripState) {
        if (exportJob?.isActive == true) return
        exportState.value = 0
        exportJob = scope.launch(Dispatchers.IO) {
            val folder = File(context.cacheDir, "export").apply { mkdirs() }
            val safeName = state.trip.value.name.filter { it.isLetterOrDigit() || it == ' ' }.trim().take(40)
            val target = File(folder, "${safeName.ifEmpty { "viaje" }}.pdf")
            val part = File(folder, "${target.name}.part")
            try {
                part.outputStream().buffered().use { out ->
                    MemoryPdf(context, images::file).write(state, out, { exportState.value = it }) { ensureActive() }
                }
                if (!part.renameTo(target)) throw IOException("Cannot finish the PDF")
                events.trySend(UiEvent.Share(target))
            } catch (e: IOException) {
                Log.e("CarlosTravels", "Export failed", e)
                message(R.string.export_failed)
            } finally {
                part.delete()
                exportState.value = null
            }
        }
    }
}
