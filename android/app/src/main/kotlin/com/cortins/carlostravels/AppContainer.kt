package com.cortins.carlostravels

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.StringRes
import com.cortins.carlostravels.data.Change
import com.cortins.carlostravels.data.ExchangeRates
import com.cortins.carlostravels.data.KnownRate
import com.cortins.carlostravels.data.Settings
import com.cortins.carlostravels.data.TripRepository
import com.cortins.carlostravels.data.UnsavedPhoto
import com.cortins.carlostravels.data.UnsavedTicket
import com.cortins.carlostravels.data.connection.Connections
import com.cortins.carlostravels.data.connection.GoogleAuth
import com.cortins.carlostravels.data.connection.KeystoreSecretStore
import com.cortins.carlostravels.data.connection.SystemNetworkStatus
import com.cortins.carlostravels.data.connection.WorkScheduler
import com.cortins.carlostravels.data.db.KeepingOpenHelperFactory
import com.cortins.carlostravels.data.media.Gallery
import com.cortins.carlostravels.data.media.ImageStore
import com.cortins.carlostravels.data.media.ImportedImage
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.Member
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.PhotoDay
import com.cortins.carlostravels.domain.Receipt
import com.cortins.carlostravels.domain.ServerInvitation
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.export.MemoryPdf
import com.cortins.carlostravels.receipts.AiReceiptReader
import com.cortins.carlostravels.receipts.GeminiReceiptReader
import com.cortins.carlostravels.receipts.ModelDownload
import com.cortins.carlostravels.receipts.ModelStatus
import com.cortins.carlostravels.receipts.OcrReceiptReader
import com.cortins.carlostravels.receipts.ReadResult
import com.cortins.carlostravels.receipts.ReadingNote
import com.cortins.carlostravels.receipts.ReceiptProcessor
import com.cortins.carlostravels.receipts.ReceiptReader
import com.cortins.carlostravels.receipts.linesOf
import com.cortins.carlostravels.receipts.readingOf
import com.cortins.carlostravels.ui.expenses.ReaderUi
import com.cortins.carlostravels.ui.motion.FreshItems
import com.cortins.carlostravels.ui.trips.TripDraft
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Things that happen once and that the screen on display reacts to. */
sealed interface UiEvent {
    class Message(@param:StringRes val text: Int, val args: List<Any> = emptyList()) : UiEvent
    class PhotosFailed(val count: Int) : UiEvent

    class OpenReceipt(val tripId: String, val receiptId: String) : UiEvent
    class Share(val file: File) : UiEvent
}

/** A photo just added whose own date, [said], is outside the trip: someone has to say which day it was. */
data class DayQuestion(val tripId: String, val photoId: String, val said: String)

/** The place photos are being added to; they share its day and, without a position of their own, its spot. */
data class PhotoPlace(val id: String, val lat: Double, val lng: Double)

/** Manual dependency injection: one instance per process. */
class AppContainer(private val context: Context) {
    val settings = Settings(context)
    private val database = KeepingOpenHelperFactory.open(context, DATABASE) {
        settings.setDatabaseDamaged(true)
    }
    val repository = TripRepository(database, settings.deviceId)
    val images = ImageStore(context)
    private val gallery = Gallery(context)
    private val textReader = OcrReceiptReader()
    private val aiReader: AiReceiptReader = GeminiReceiptReader { textReader.texts(it) }
    private val exchangeRates = ExchangeRates(context)

    /** The rate for an expense of [day], or the last one known without network. */
    suspend fun exchangeRate(day: String, from: String, to: String): KnownRate? = exchangeRates.rate(day, from, to)
    val ocrReader: ReceiptReader = textReader
    val processor = ReceiptProcessor(repository, aiReader, images::file, onNote = ::noteReading)

    val events = Channel<UiEvent>(Channel.BUFFERED)

    /** Work that must finish even if the screen that started it goes away. */
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, error ->
                Log.e("CarlosTravels", "Background work failed", error)
                message(R.string.save_failed)
            },
    )

    private val readerState = MutableStateFlow(ReaderUi())
    val reader: StateFlow<ReaderUi> = readerState
    private val importState = MutableStateFlow<Pair<Int, Int>?>(null)
    val importing: StateFlow<Pair<Int, Int>?> = importState
    private val exportState = MutableStateFlow<Int?>(null)
    val exporting: StateFlow<Int?> = exportState
    private val importQueue = Mutex()
    private val retryQueue = Mutex()
    private var exportJob: Job? = null
    /** Just added here: the screens animate each of these once. */
    val fresh = FreshItems()
    private val unsavedTicketState = MutableStateFlow(settings.unsavedTickets().filter { File(it.path).exists() })

    /** Camera shots of tickets that are safe on disk but not in any trip. */
    val unsavedTickets: StateFlow<List<UnsavedTicket>> = unsavedTicketState

    private fun message(text: Int, vararg args: Any) {
        events.trySend(UiEvent.Message(text, args.toList()))
    }

    // Connection

    val googleAuth = GoogleAuth(context)
    val connections = Connections(
        context, repository, images, settings, KeystoreSecretStore(context), SystemNetworkStatus(context),
        WorkScheduler(context), googleAuth::tokens, scope,
        deviceName = { android.os.Build.MODEL.orEmpty().take(40).ifBlank { "Android" } },
    )

    /** In the container's scope: leaving the question does not cut the pairing in half. */
    suspend fun joinServer(group: Group, server: ServerInvitation): Problem? = scope.async {
        val connection = connections.of(group.id)
        try {
            connection.connectServer(server.url, server.code, group)
            scope.launch { connection.sync() }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            connection.problemOf(e)
        }
    }.await()

    /** In the container's scope, for the same reason. False when something is still to be uploaded. */
    suspend fun leaveGroup(groupId: String, removeTrips: Boolean): Boolean =
        scope.async { connections.leave(groupId, removeTrips) }.await()

    // Groups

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

    /**
     * Returns once the trip is stored, so that its screen finds it. Saving the same form again,
     * with the same [formId], writes the same entities instead of new ones.
     */
    suspend fun saveTrip(
        existing: TripState?,
        draft: TripDraft,
        formId: String = newId(),
        groupId: String? = settings.groups.value.singleOrNull()?.id,
    ): String {
        val tripId = existing?.trip?.id ?: formId
        // Noted before anything is written, so that it is never sent anywhere else.
        if (existing == null && groupId != null) settings.setTripGroup(tripId, groupId)
        // The accounts are already in this currency: it cannot change under them.
        val currency = existing?.takeIf { it.expenses.isNotEmpty() || it.receipts.isNotEmpty() }
            ?.trip?.value?.baseCurrency ?: draft.baseCurrency
        val changes = mutableListOf(
            Change.put(
                EntityType.TRIP, tripId, tripId,
                Trip(draft.name, draft.startDate, draft.endDate, currency, existing?.trip?.value?.closedAt),
            ),
        )
        val kept = mutableSetOf<String>()
        for ((index, member) in draft.members.withIndex()) {
            val id = member.id ?: UUID.nameUUIDFromBytes("$formId/$index".toByteArray()).toString()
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
        if (existing == null) changes += categoriesFor(tripId, formId, groupId)
        // In the container's scope: leaving the form must not cancel the write.
        scope.async { repository.write(changes) }.await()
        return tripId
    }

    /**
     * A new trip starts with the categories of the one of its group that starts latest. Without
     * a group, only of those that never had one, so that no name crosses from one to another.
     */
    private suspend fun categoriesFor(tripId: String, formId: String, groupId: String?): List<Change> {
        val latest = repository.tripList()
            .filter { it.id != tripId && settings.groupOf(it.id) == groupId }
            .filter { groupId != null || !settings.wasInAGroup(it.id) }
            .maxByOrNull { it.value.startDate } ?: return emptyList()
        val set = repository.tripStateNow(latest.id)?.categories ?: return emptyList()
        // The same form saved twice writes the same entities.
        return set.forNewTrip { UUID.nameUUIDFromBytes("$formId/category/$it".toByteArray()).toString() }
            .map { (id, category) -> Change.put(EntityType.CATEGORY, tripId, id, category) }
    }

    fun launchWrite(block: suspend TripRepository.() -> Unit) {
        scope.launch { repository.block() }
    }

    /**
     * For forms, which stay open until this says the data is stored. The write itself runs in the
     * container's scope, so leaving the screen does not cancel it.
     */
    suspend fun trySave(block: suspend () -> Unit): Boolean = scope.async {
        try {
            block()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("CarlosTravels", "Cannot save", e)
            message(R.string.save_failed)
            false
        }
    }.await()

    fun delete(entity: String, tripId: String, id: String) = launchWrite { delete(entity, tripId, id) }

    inline fun <reified T> put(entity: String, tripId: String, id: String, value: T) =
        launchWrite { put(entity, tripId, id, value) }

    // Photos

    private suspend fun recordPhoto(
        image: ImportedImage,
        tripId: String,
        authorId: String,
        day: String,
        place: PhotoPlace? = null,
        /** Where to leave the question about its date; a shot just taken is never asked about. */
        questions: MutableList<DayQuestion>? = null,
    ): PhotoDay.Landing {
        val info = image.info
        val now = System.currentTimeMillis()
        val trip = repository.tripStateNow(tripId)?.trip?.value
        val landing = when {
            place != null || trip == null -> PhotoDay.Landing(
                if (place != null) day else info.day ?: day,
                info.takenAt?.takeIf { place == null || info.day == day } ?: Dates.onDay(day, info.takenAt ?: now),
                false,
            )
            else -> PhotoDay.of(info.day, info.takenAt, trip, day, now)
        }
        val located = info.lat != null && info.lng != null
        val id = newId()
        // Announced before the screen can see it.
        fresh.add(id)
        try {
            repository.put(
                EntityType.PHOTO, tripId, id,
                Photo(
                    mediaId = image.mediaId,
                    authorId = authorId,
                    takenAt = landing.takenAt,
                    day = landing.day,
                    lat = if (located) info.lat else place?.lat,
                    lng = if (located) info.lng else place?.lng,
                    width = image.width,
                    height = image.height,
                    original = image.original,
                    placeId = place?.id,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A full disk must not leave files without an entry.
            images.discard(image)
            throw e
        }
        if (landing.outsideTrip && info.day != null) questions?.add(DayQuestion(tripId, id, info.day))
        return landing
    }

    /** The day where photos have just been added, for the diary to open on it. */
    val arrivedDay = MutableStateFlow<Pair<String, String>?>(null)

    /** Waiting to be asked. Here and not in a screen, so that rotating does not lose them. */
    val dayQuestions = MutableStateFlow<List<DayQuestion>>(emptyList())

    fun dismissDayQuestions(tripId: String) = dayQuestions.update { list -> list.filter { it.tripId != tripId } }

    /** Each photo goes to its day in [days], keeping its time of day. */
    fun answerDayQuestions(tripId: String, days: Map<String, String>) {
        dayQuestions.update { list -> list.filter { it.photoId !in days } }
        scope.launch {
            val state = repository.tripStateNow(tripId) ?: return@launch
            val changes = state.photos.mapNotNull { record ->
                val day = days[record.id]?.takeIf { it != record.value.day } ?: return@mapNotNull null
                val moved = record.value.copy(day = day, takenAt = Dates.onDay(day, record.value.takenAt))
                Change.put(EntityType.PHOTO, tripId, record.id, moved)
            }
            if (changes.isNotEmpty()) repository.write(changes)
            days.values.firstOrNull()?.let { arrivedDay.value = tripId to it }
        }
    }

    fun addPhotos(tripId: String, authorId: String, day: String, uris: List<Uri>, place: PhotoPlace? = null) {
        if (uris.isEmpty()) return
        scope.launch {
            importQueue.withLock {
                var failed = 0
                val questions = mutableListOf<DayQuestion>()
                var first: String? = null
                try {
                    uris.forEachIndexed { index, uri ->
                        importState.value = index + 1 to uris.size
                        try {
                            val image = images.import(uri, keepOriginal = true)
                            if (image == null) {
                                failed++
                            } else {
                                val landing = recordPhoto(image, tripId, authorId, day, place, questions)
                                // The diary opens where the first one landed.
                                if (first == null) first = landing.day.also { arrivedDay.value = tripId to it }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.e("CarlosTravels", "Cannot add a photo", e)
                            failed++
                        }
                    }
                } finally {
                    importState.value = null
                }
                if (failed > 0) events.trySend(UiEvent.PhotosFailed(failed))
                dayQuestions.update { it + questions }
            }
        }
    }

    /**
     * Files of photos that were never recorded because the process died halfway. Never when the
     * database is not the one those files were written for: after a damaged one was set aside,
     * every photo would look abandoned.
     */
    suspend fun removeUnrecordedMedia(): Int {
        val folder = context.getDatabasePath(DATABASE).parentFile
        val setAside = folder?.list().orEmpty().any { KeepingOpenHelperFactory.DAMAGED in it }
        if (setAside || settings.databaseDamaged.value) return 0
        return try {
            val mentioned = repository.mentionedIds() ?: return 0
            if (settings.databaseDamaged.value) 0 else images.removeUnrecorded(mentioned)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("CarlosTravels", "Cannot look for abandoned files", e)
            0
        }
    }

    /** A shot from the in-app camera also goes to the phone's gallery. */
    fun addCameraPhoto(tripId: String, authorId: String, day: String, shot: File, place: PhotoPlace? = null) {
        scope.launch(Dispatchers.IO) {
            val (stored, inGallery) = storeShot(tripId, authorId, day, shot, place)
            when {
                stored || inGallery -> {
                    if (!stored) events.trySend(UiEvent.PhotosFailed(1))
                    if (!inGallery) message(R.string.gallery_copy_failed)
                    forgetShot(shot)
                    retryUnsavedPhotos()
                }
                else -> {
                    // Nowhere else holds this picture: out of the cache, which the system
                    // empties when the phone is full, and remembered to try again.
                    val kept = keepShot(shot)
                    settings.addUnsavedPhoto(UnsavedPhoto(tripId, authorId, day, kept.path))
                    message(R.string.photo_kept)
                }
            }
        }
    }

    /** Whether the shot is now in the trip, and whether it is in the gallery. */
    private suspend fun storeShot(
        tripId: String,
        authorId: String,
        day: String,
        shot: File,
        place: PhotoPlace? = null,
    ): Pair<Boolean, Boolean> {
        // Gallery first: if there is no room for our copies, the shot still exists.
        val inGallery = galleryCopy(shot)
        var stored = false
        try {
            val image = images.import("image/jpeg", keepOriginal = true) { shot.inputStream() }
            if (image != null) {
                arrivedDay.value = tripId to recordPhoto(image, tripId, authorId, day, place).day
                stored = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("CarlosTravels", "Cannot add a shot", e)
        }
        return stored to inGallery
    }

    /**
     * Shots that could be stored nowhere when they were taken. Each stays on disk until it is in
     * the trip or in the gallery; if its trip is gone, the gallery is the only place left.
     */
    suspend fun retryUnsavedPhotos() {
        if (!retryQueue.tryLock()) return
        try {
            for (photo in settings.unsavedPhotos()) {
                val shot = File(photo.path)
                if (!shot.exists()) {
                    settings.removeUnsavedPhoto(photo.path)
                    continue
                }
                val tripExists = try {
                    repository.tripStateNow(photo.tripId) != null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
                val (stored, inGallery) = if (tripExists) {
                    storeShot(photo.tripId, photo.authorId, photo.day, shot)
                } else {
                    false to galleryCopy(shot)
                }
                if (stored || inGallery) {
                    settings.removeUnsavedPhoto(photo.path)
                    forgetShot(shot)
                    message(if (stored) R.string.photo_recovered else R.string.photo_recovered_gallery)
                }
            }
        } finally {
            retryQueue.unlock()
        }
    }

    // Shots of a form that is not saved yet: in the gallery from the start, and out of the cache.

    private val galleryLock = Mutex()

    private fun galleryMark(shot: File) = File("${shot.path}.saved")

    /** Once per shot, however many times it is asked for. */
    private suspend fun galleryCopy(shot: File): Boolean = galleryLock.withLock {
        val mark = galleryMark(shot)
        if (mark.exists()) return@withLock true
        shot.exists() && gallery.save(shot, "CarlosTravels_${System.currentTimeMillis()}.jpg", "image/jpeg")
            .also { saved -> if (saved) runCatching { mark.createNewFile() } }
    }

    private fun forgetShot(shot: File) {
        shot.delete()
        galleryMark(shot).delete()
    }

    /** Where the shot now is; renaming takes no space, so this works on a full phone too. */
    fun keepFormShot(shot: File): File {
        val folder = File(context.filesDir, FORM_SHOTS).apply { mkdirs() }
        val kept = File(folder, shot.name).takeIf { shot.renameTo(it) } ?: shot
        scope.launch(Dispatchers.IO) { galleryCopy(kept) }
        return kept
    }

    /** The form did not take them: they stay in the gallery, or are tried again if they cannot. */
    fun dropFormShots(tripId: String, authorId: String, day: String, paths: List<String>) {
        if (paths.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            paths.map(::File).forEach { shot ->
                if (galleryCopy(shot)) {
                    forgetShot(shot)
                } else if (shot.exists()) {
                    settings.addUnsavedPhoto(UnsavedPhoto(tripId, authorId, day, shot.path))
                    message(R.string.photo_kept)
                }
            }
        }
    }

    /** Forms that never came back, the app having been closed on them. */
    private suspend fun sweepFormShots() {
        val waiting = settings.unsavedPhotos().map { it.path }.toSet()
        val old = System.currentTimeMillis() - FORM_SHOT_LIFE_MS
        File(context.filesDir, FORM_SHOTS).listFiles().orEmpty()
            .filter { it.extension == "jpg" && it.path !in waiting && it.lastModified() < old }
            .forEach { if (galleryCopy(it)) forgetShot(it) }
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

    /** The original of a photo from another phone, when someone asks for it. */
    fun fetchOriginal(photo: Photo) {
        scope.launch {
            val fetched = try {
                connections.fetchOriginal(photo.mediaId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("CarlosTravels", "Original not fetched: ${e.javaClass.simpleName}")
                false
            }
            if (fetched) fetchedState.value++ else message(R.string.original_fetch_failed)
        }
    }

    private val fetchedState = MutableStateFlow(0)

    /** Counts originals brought on demand, so that a screen looks for the file again. */
    val fetched: StateFlow<Int> = fetchedState

    // Tickets

    /** Keeps what happened with a reading, to tell the person. */
    private fun noteReading(receiptId: String, result: ReadResult) {
        ReadingNote.after(result, settings.readingNotes.value[receiptId])?.let { settings.setReadingNote(receiptId, it) }
    }

    /** "Volver a leer": the ticket is read again, by the person's choice. */
    fun rereadTicket(tripId: String, receiptId: String) {
        if (readerState.value.reading != null) return
        readerState.update { it.copy(reading = receiptId) }
        scope.launch(Dispatchers.IO) {
            try {
                val state = repository.tripStateNow(tripId) ?: return@launch
                val receipt = state.receipts.firstOrNull { it.id == receiptId } ?: return@launch
                val file = images.file(receipt.value.mediaId)
                if (file.exists()) readTicket(state, receiptId, file, open = true)
            } finally {
                readerState.update { it.copy(reading = null, readingLines = null) }
            }
        }
    }

    private suspend fun readTicket(state: TripState, receiptId: String, image: File, open: Boolean) {
        val tripId = state.trip.id
        val result = aiReader.read(image, state.trip.value.baseCurrency, state.categories)
        currentCoroutineContext().ensureActive()
        noteReading(receiptId, result)
        val proposal = when (result) {
            is ReadResult.Read -> result.proposal
            is ReadResult.Failed -> result.partial
            is ReadResult.Deferred -> null
        }
        val ok = result is ReadResult.Read && result.proposal.ok
        val readingId = newId()
        val reading = readingOf(receiptId, repository.deviceId, System.currentTimeMillis(), ok, proposal)
        if (result !is ReadResult.Deferred) {
            repository.put(EntityType.RECEIPT_READING, tripId, readingId, reading)
        } else {
            // It stays waiting and is read later; not at once, the model has just said no.
            scope.launch {
                delay(BUSY_RETRY)
                processor.unmarkAttempted(receiptId)
            }
        }
        // The form opens with the total; the lines join it when they are ready.
        if (ok) readerState.update { it.copy(reading = null, readingLines = receiptId) }
        if (open) events.trySend(UiEvent.OpenReceipt(tripId, receiptId))
        if (ok) {
            val lines = aiReader.linesOf(image, proposal?.currency ?: state.trip.value.baseCurrency, state.categories)
            if (lines.isNotEmpty()) {
                repository.put(EntityType.RECEIPT_READING, tripId, readingId, reading.copy(items = lines))
            }
        }
    }

    suspend fun refreshReader() {
        val status = aiReader.status()
        readerState.update { it.copy(status = status) }
    }

    fun downloadModel() {
        if (readerState.value.download != null) return
        // Already under way when the app came back: how much there was to do is not known.
        val resumed = readerState.value.status == ModelStatus.DOWNLOADING
        readerState.update { it.copy(download = ModelDownload(0), downloadFailed = false) }
        scope.launch {
            var failed = false
            try {
                aiReader.download().collect { news ->
                    readerState.update { it.copy(download = news.after(it.download, resumed)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("CarlosTravels", "Model download failed", e)
                failed = true
                message(R.string.model_download_failed)
            } finally {
                readerState.update { it.copy(download = null, downloadFailed = failed) }
                refreshReader()
                if (!failed && readerState.value.status == ModelStatus.AVAILABLE) message(R.string.model_ready)
                processor.wake()
            }
        }
    }

    /**
     * Stores the ticket first, so it is never lost, then reads it here when this phone can.
     * Either way the person confirms before an expense exists. A camera [shot] is deleted only
     * once the ticket is saved; if it cannot be, it is kept and offered again.
     */
    fun addReceipt(state: TripState, day: String, open: () -> java.io.InputStream?, shot: File? = null) {
        scope.launch(Dispatchers.IO) {
            val tripId = state.trip.id
            val receiptId = newId()
            val image = storeTicket(state, receiptId, day, open)
            if (image == null) {
                if (shot != null) {
                    val kept = keepShot(shot)
                    val ticket = UnsavedTicket(tripId, day, kept.path)
                    if (kept.path != shot.path) settings.removeUnsavedTicket(shot.path)
                    settings.addUnsavedTicket(ticket)
                    unsavedTicketState.update { list ->
                        list.filter { it.path != shot.path && it.path != kept.path } + ticket
                    }
                }
                message(R.string.receipt_failed_save)
                return@launch
            }
            shot?.let(::forgetTicket)
            shot?.delete()
            refreshReader()
            val status = readerState.value.status
            if (status != ModelStatus.AVAILABLE) {
                // Not tried here: it must still be read once the model is ready.
                processor.unmarkAttempted(receiptId)
                message(
                    when (status) {
                        ModelStatus.DOWNLOADABLE -> R.string.receipt_saved_downloadable
                        ModelStatus.DOWNLOADING -> R.string.receipt_saved_downloading
                        else -> R.string.receipt_saved_by_hand
                    },
                )
                return@launch
            }
            readerState.update { it.copy(reading = receiptId) }
            try {
                readTicket(state, receiptId, images.file(image.mediaId), open = true)
            } finally {
                readerState.update { it.copy(reading = null, readingLines = null) }
            }
        }
    }

    /** Null when nothing was saved; then no file of ours is left behind. */
    private suspend fun storeTicket(
        state: TripState,
        receiptId: String,
        day: String,
        open: () -> java.io.InputStream?,
    ): ImportedImage? {
        var image: ImportedImage? = null
        return try {
            val imported = images.import(null, keepOriginal = false) { open() ?: throw IOException("Cannot open ticket") }
                ?: return null
            image = imported
            processor.markAttempted(receiptId)
            repository.put(
                EntityType.RECEIPT, state.trip.id, receiptId,
                Receipt(
                    imported.mediaId, state.myMemberId, System.currentTimeMillis(),
                    day.ifEmpty { LocalDate.now().toString() },
                ),
            )
            imported
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("CarlosTravels", "Cannot save a ticket", e)
            image?.let(images::discard)
            null
        }
    }

    /**
     * Moves a shot out of the cache, which the system empties when the phone runs out of room:
     * exactly when a ticket cannot be saved. Renaming takes no space.
     */
    private fun keepShot(shot: File): File {
        val folder = File(context.filesDir, UNSAVED_FOLDER)
        if (shot.parentFile == folder) return shot
        folder.mkdirs()
        val kept = File(folder, shot.name)
        return if (shot.renameTo(kept)) kept else shot
    }

    private fun forgetTicket(shot: File) {
        settings.removeUnsavedTicket(shot.path)
        unsavedTicketState.update { list -> list.filter { it.path != shot.path } }
    }

    fun retryTicket(ticket: UnsavedTicket) {
        // Off the list while it is tried, so the question does not stay on screen.
        hideTicket(ticket)
        scope.launch(Dispatchers.IO) {
            val state = repository.tripStateNow(ticket.tripId)
            if (state == null) {
                unsavedTicketState.update { it + ticket }
                message(R.string.receipt_failed_save)
                return@launch
            }
            val me = settings.myMember(ticket.tripId, state.members.map { it.id to it.value.name })
            val shot = File(ticket.path)
            addReceipt(state.copy(myMemberId = me), ticket.day, { shot.inputStream() }, shot)
        }
    }

    fun saveTicketToGallery(ticket: UnsavedTicket) {
        scope.launch(Dispatchers.IO) {
            val shot = File(ticket.path)
            if (gallery.save(shot, "CarlosTravels_ticket_${System.currentTimeMillis()}.jpg", "image/jpeg")) {
                forgetTicket(shot)
                shot.delete()
                message(R.string.ticket_saved_to_gallery)
            } else {
                message(R.string.ticket_gallery_failed)
            }
        }
    }

    /** Asked again the next time the app starts: the shot stays where it is. */
    fun hideTicket(ticket: UnsavedTicket) {
        unsavedTicketState.update { list -> list - ticket }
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("CarlosTravels", "Export failed", e)
                message(R.string.export_failed)
            } finally {
                part.delete()
                exportState.value = null
            }
        }
    }

    // Last on purpose: it runs at once on another thread and uses what is declared above.
    init {
        scope.launch(Dispatchers.IO) {
            images.cleanUpPartial()
            retryUnsavedPhotos()
            sweepFormShots()
            removeUnrecordedMedia()
        }
    }

    private companion object {
        const val BUSY_RETRY = 60_000L
        const val FORM_SHOTS = "form-shots"
        const val FORM_SHOT_LIFE_MS = 24 * 3_600_000L
        const val UNSAVED_FOLDER = "unsaved"
        const val DATABASE = "carlos-travels.db"
    }
}
