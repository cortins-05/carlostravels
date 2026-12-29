package com.cortins.carlostravels.ui.trip

import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.photopicker.activity.PickMultipleVisualMedia
import androidx.photopicker.activity.PickVisualMedia
import androidx.photopicker.activity.PickVisualMediaRequest
import com.cortins.carlostravels.AppContainer
import com.cortins.carlostravels.PhotoPlace
import com.cortins.carlostravels.data.Change
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.PendingReceipt
import com.cortins.carlostravels.domain.Place
import com.cortins.carlostravels.domain.ReceiptProposal
import com.cortins.carlostravels.domain.ReceiptReading
import com.cortins.carlostravels.domain.Stops
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.domain.completed
import com.cortins.carlostravels.receipts.ModelStatus
import com.cortins.carlostravels.receipts.ReadResult
import com.cortins.carlostravels.receipts.ReadingNote
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.diary.DiaryActions
import com.cortins.carlostravels.ui.diary.DiaryScreen
import com.cortins.carlostravels.ui.edit.ExpenseEditor
import com.cortins.carlostravels.ui.edit.IncomingLines
import com.cortins.carlostravels.ui.edit.NoteEditor
import com.cortins.carlostravels.ui.edit.OriginalState
import com.cortins.carlostravels.ui.edit.OriginalViewer
import com.cortins.carlostravels.ui.edit.PhotoEditor
import com.cortins.carlostravels.ui.edit.PlaceEditor
import com.cortins.carlostravels.ui.edit.Prefill
import com.cortins.carlostravels.ui.edit.expenseFrom
import com.cortins.carlostravels.ui.expenses.CategoriesScreen
import com.cortins.carlostravels.ui.expenses.ExpensesActions
import com.cortins.carlostravels.ui.expenses.ExpensesScreen
import com.cortins.carlostravels.ui.map.GeoPoint
import com.cortins.carlostravels.ui.map.MapScreen
import com.cortins.carlostravels.ui.memory.GalleryScreen
import com.cortins.carlostravels.ui.memory.MemoryScreen
import com.cortins.carlostravels.ui.motion.Entrance
import com.cortins.carlostravels.ui.motion.FreshItems
import com.cortins.carlostravels.ui.motion.LocalFresh
import com.cortins.carlostravels.ui.motion.LocalReducedMotion
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.entering
import com.cortins.carlostravels.ui.motion.rememberPlay
import com.cortins.carlostravels.ui.theme.LocalDarkTheme
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import com.cortins.carlostravels.ui.trips.MemberDraft
import com.cortins.carlostravels.ui.trips.TripDraft
import com.cortins.carlostravels.ui.trips.TripFormScreen
import java.io.File
import java.io.FileInputStream
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private class Loaded(val state: TripState?)

/** Which full screen form is open over the tabs, as "kind" or "kind:id". */
/** Longer than any double tap, shorter than anyone going to the camera and coming back. */
private const val CAMERA_GAP_MS = 1000L

private object Editor {
    const val NOTE = "note"
    const val PLACE = "place"
    const val EXPENSE = "expense"
    const val PHOTO = "photo"
    const val ORIGINAL = "original"
    const val GALLERY = "gallery"
    const val CATEGORIES = "categories"
    const val TRIP = "trip"

    /** Confirm a ticket with its reading. */
    const val REVIEW = "review"

    /** Fill a ticket by hand. */
    const val BY_HAND = "byhand"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripRoute(
    container: AppContainer,
    tripId: String,
    receiptToOpen: String?,
    onReceiptOpened: () -> Unit,
    onLeave: () -> Unit,
) {
    val context = LocalContext.current
    val loaded by remember(tripId) {
        container.repository.tripState(tripId) { container.settings.myMember(tripId, it) }.map(::Loaded)
    }.collectAsStateWithLifecycle(null)
    val state = loaded?.state
    if (state == null) {
        // Loading, or deleted.
        if (loaded != null) LaunchedEffect(tripId) { onLeave() }
        Box(Modifier.fillMaxSize().background(Theme.colors.paper))
        return
    }
    val reader by container.reader.collectAsStateWithLifecycle()
    val readingNotes by container.settings.readingNotes.collectAsStateWithLifecycle()
    val importing by container.importing.collectAsStateWithLifecycle()
    val exporting by container.exporting.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(Tab.DIARY) }
    var chosenDay by rememberSaveable { mutableStateOf<String?>(null) }
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var choosingPhoto by rememberSaveable { mutableStateOf(false) }
    var shotPath by rememberSaveable { mutableStateOf<String?>(null) }
    var shotIsReceipt by rememberSaveable { mutableStateOf(false) }
    // The collage and the map camera play once per visit to the trip.
    var memorySeen by rememberSaveable { mutableStateOf(false) }
    var routeSeen by rememberSaveable { mutableStateOf(false) }

    val today = LocalDate.now().toString()
    val day = chosenDay?.takeIf { it in state.days }
        ?: today.takeIf { it in state.days } ?: state.days.firstOrNull() ?: today

    // Photos land on the day they were taken, which need not be the page that was open.
    val arrived by container.arrivedDay.collectAsStateWithLifecycle()
    LaunchedEffect(arrived) {
        arrived?.takeIf { it.first == state.trip.id }?.let {
            chosenDay = it.second
            container.arrivedDay.value = null
        }
    }

    // Keeps where each page of the diary was while a form or another tab is in front.
    val pages = rememberSaveableStateHolder()

    LaunchedEffect(Unit) { container.refreshReader() }
    // A download started before this process: follow it to show its progress.
    LaunchedEffect(reader.status) {
        if (reader.status == ModelStatus.DOWNLOADING) container.downloadModel()
    }
    LaunchedEffect(receiptToOpen, state.pending) {
        val pending = state.pending.firstOrNull { it.receipt.id == receiptToOpen } ?: return@LaunchedEffect
        // Never pull the rug from under a form that is already open.
        if (editor == null) {
            editor = if (pending.state == PendingReceipt.State.READY) {
                "${Editor.REVIEW}:${pending.receipt.id}"
            } else {
                "${Editor.BY_HAND}:${pending.receipt.id}"
            }
        }
        onReceiptOpened()
    }

    fun addTicket(open: () -> java.io.InputStream?, shot: File? = null) =
        container.addReceipt(state, day, open, shot)

    val photoPicker = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { uris: List<Uri> ->
        container.addPhotos(state.trip.id, state.myMemberId, day, uris)
    }
    val receiptPicker = rememberLauncherForActivityResult(PickVisualMedia()) { uri: Uri? ->
        if (uri != null) addTicket({ context.contentResolver.openInputStream(uri) })
    }
    var cameraAsked by remember { mutableStateOf<Long?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val shot = shotPath?.let(::File)
        shotPath = null
        if (shot != null && taken && shot.length() > 0) {
            if (shotIsReceipt) {
                addTicket({ FileInputStream(shot) }, shot)
            } else {
                container.addCameraPhoto(state.trip.id, state.myMemberId, day, shot)
            }
        } else {
            shot?.delete()
        }
    }

    fun takePicture(receipt: Boolean) {
        // A second tap before the camera covers the screen would open another one on top, and
        // only the last of the two shots would have anyone to collect it.
        val now = SystemClock.elapsedRealtime()
        if (cameraAsked?.let { now - it < CAMERA_GAP_MS } == true) return
        cameraAsked = now
        val folder = File(context.cacheDir, "camera").apply { mkdirs() }
        val shot = File(folder, "${newId()}.jpg")
        shotPath = shot.path
        shotIsReceipt = receipt
        try {
            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", shot))
        } catch (_: ActivityNotFoundException) {
            container.events.trySend(com.cortins.carlostravels.UiEvent.Message(R.string.no_camera))
        }
    }

    fun pickPhotos() {
        photoPicker.launch(
            PickVisualMediaRequest.Builder()
                .setMediaType(PickVisualMedia.ImageOnly)
                // Where the system supports it, keeps the GPS position for the map.
                .setLocationMetadataAccessRequested(true)
                .build(),
        )
    }

    val open = editor
    if (open == null) {
        BackHandler(enabled = tab != Tab.DIARY) { tab = Tab.DIARY }
        Box(Modifier.fillMaxSize()) {
            TripScaffold(tab, { tab = it }) {
                when (tab) {
                    Tab.DIARY -> pages.SaveableStateProvider(Tab.DIARY.name) { DiaryScreen(
                        state, day,
                        DiaryActions(
                            selectDay = { chosenDay = it },
                            openPhoto = { editor = "${Editor.PHOTO}:$it" },
                            openNote = { editor = "${Editor.NOTE}:$it" },
                            openPlace = { editor = "${Editor.PLACE}:$it" },
                            openExpense = { editor = "${Editor.EXPENSE}:$it" },
                            add = { adding = true },
                            allTrips = onLeave,
                            editTrip = { editor = Editor.TRIP },
                        ),
                    ) }
                    Tab.MAP -> MapScreen(state, dark = LocalDarkTheme.current, reveal = !routeSeen, onRevealed = { routeSeen = true })
                    Tab.EXPENSES -> ExpensesScreen(
                        state, reader.copy(notes = readingNotes),
                        ExpensesActions(
                            openExpense = { editor = "${Editor.EXPENSE}:$it" },
                            addManual = { editor = Editor.EXPENSE },
                            photograph = { takePicture(receipt = true) },
                            chooseReceipt = {
                                receiptPicker.launch(
                                    PickVisualMediaRequest.Builder().setMediaType(PickVisualMedia.ImageOnly).build(),
                                )
                            },
                            categories = { editor = Editor.CATEGORIES },
                            review = { editor = "${Editor.REVIEW}:$it" },
                            fillByHand = { editor = "${Editor.BY_HAND}:$it" },
                            downloadModel = container::downloadModel,
                            reread = { container.rereadTicket(tripId, it) },
                        ),
                    )
                    Tab.MEMORY -> MemoryScreen(
                        state, exporting,
                        animate = !memorySeen,
                        onShown = { memorySeen = true },
                        onShare = { container.export(state) },
                        onGallery = { editor = Editor.GALLERY },
                    )
                }
            }
            DoneStamp(Modifier.align(Alignment.Center))
            val progress = importing
            if (progress != null) {
                Text(
                    stringResource(R.string.importing, progress.first, progress.second),
                    style = Type.bold, color = Theme.colors.onFill,
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().background(Theme.colors.teal).padding(10.dp),
                )
            }
        }
    } else {
        key(open) {
            EditorContent(
                container, state, open.substringBefore(':'), open.substringAfter(':', "").ifEmpty { null },
                day, open = { editor = it }, close = { editor = null }, goTo = { chosenDay = it },
            )
        }
    }

    // Never over a form, and only once everything has been imported.
    if (open == null && !adding && importing == null) PhotoDayQuestions(container, state)

    if (adding) {
        ModalBottomSheet(onDismissRequest = { adding = false; choosingPhoto = false }) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
                Text(
                    stringResource(R.string.add_to_diary), style = Type.heading(22),
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                )
                fun choose(action: () -> Unit) {
                    adding = false
                    choosingPhoto = false
                    action()
                }
                if (choosingPhoto) {
                    SheetOption(AppIcons.Camera, stringResource(R.string.take_photo)) { choose { takePicture(false) } }
                    SheetOption(AppIcons.Image, stringResource(R.string.choose_photos)) { choose(::pickPhotos) }
                } else {
                    SheetOption(AppIcons.Camera, stringResource(R.string.add_photo)) { choosingPhoto = true }
                    SheetOption(AppIcons.Note, stringResource(R.string.add_note)) { choose { editor = Editor.NOTE } }
                    SheetOption(AppIcons.Pin, stringResource(R.string.add_place)) { choose { editor = Editor.PLACE } }
                    SheetOption(AppIcons.Euro, stringResource(R.string.add_expense)) { choose { editor = Editor.EXPENSE } }
                }
            }
        }
    }
}

@Composable
private fun SheetOption(icon: ImageVector, text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Theme.colors.tealAccent)
        Spacer(Modifier.width(16.dp))
        Text(text, style = Type.bold)
    }
}

@Composable
private fun EditorContent(
    container: AppContainer,
    state: TripState,
    kind: String,
    id: String?,
    day: String,
    open: (String) -> Unit,
    close: () -> Unit,
    /** Something was added or moved there: it is the page to come back to. */
    goTo: (String) -> Unit,
) {
    val tripId = state.trip.id
    val me = state.myMemberId
    val now = System.currentTimeMillis()
    // Kept across rotation: saving the same form twice writes the same entity.
    val newEntityId = rememberSaveable { newId() }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }

    val tripDays = TripState.dateRange(state.trip.value.startDate, state.trip.value.endDate)
    fun new(id: String?) = if (id == null) listOf(newEntityId) else emptyList()

    /** The form stays open, with what was typed, unless the data is really stored. */
    fun save(added: List<String> = emptyList(), lands: String? = null, write: suspend () -> Unit) {
        if (saving) return
        saving = true
        // Announced before the write, so that the page already knows when it shows it.
        added.forEach(container.fresh::add)
        scope.launch {
            val stored = container.trySave(write)
            saving = false
            // Nothing happened, so there is nothing left to show for it.
            if (stored) {
                lands?.let(goTo)
                close()
            } else {
                added.forEach { container.fresh.take(it) }
            }
        }
    }
    // The new categories of the expense being saved: written with it or not at all.
    var created: Map<String, Category> = emptyMap()
    suspend fun saveExpense(expenseId: String, expense: Expense) {
        val categories = created.map { Change.put(EntityType.CATEGORY, tripId, it.key, it.value) }
        container.repository.write(categories + Change.put(EntityType.EXPENSE, tripId, expenseId, expense))
    }
    val near = remember { Stops.of(state).lastOrNull()?.let { GeoPoint(it.lat, it.lng) } }
    fun blankExpense() = Expense(
        authorId = me, payerId = me, title = "", amountMinor = 0, currency = state.trip.value.baseCurrency,
        rateToBase = "1", category = Category.OTHER, day = day, participantIds = state.members.map { it.id },
    )

    /** The entity being edited is gone: deleted here or on another phone. */
    @Composable
    fun Gone() = LaunchedEffect(Unit) { close() }

    fun delete(entity: String, entityId: String) {
        container.delete(entity, tripId, entityId)
        close()
    }

    when (kind) {
        Editor.TRIP -> TripFormScreen(
            initial = TripDraft(
                state.trip.value.name, state.trip.value.startDate, state.trip.value.endDate,
                state.trip.value.baseCurrency,
                state.members.map {
                    MemberDraft(it.id, it.value.name, it.value.color, it.id == me, state.isMemberInUse(it.id))
                },
            ),
            editing = true,
            currencyLocked = state.expenses.isNotEmpty() || state.receipts.isNotEmpty(),
            onSave = { save { container.saveTrip(state, it, newEntityId) } },
            onDelete = { delete(EntityType.TRIP, tripId) },
            onClose = close,
        )

        Editor.NOTE -> {
            val record = state.notes.firstOrNull { it.id == id }
            if (id != null && record == null) return Gone()
            val initial = record?.value ?: remember { Note(me, "", Dates.onDay(day, now), day) }
            NoteEditor(
                initial, record != null,
                onSave = { save(new(id), it.day.takeIf { day -> day != record?.value?.day }) { container.repository.put(EntityType.NOTE, tripId, id ?: newEntityId, it) } },
                onDelete = record?.let { { delete(EntityType.NOTE, it.id) } },
                onClose = close,
                tripDays = tripDays,
            )
        }

        Editor.PLACE -> {
            val record = state.places.firstOrNull { it.id == id }
            if (id != null && record == null) return Gone()
            val initial = record?.value ?: remember {
                Place(me, "", Double.NaN, Double.NaN, Dates.onDay(day, now), day)
            }
            PlaceEditor(
                initial, record != null, near,
                onSave = { place, added ->
                    val placeId = id ?: newEntityId
                    save(new(id), place.day.takeIf { it != record?.value?.day }) {
                        // Its photos follow it to another day.
                        val moved = if (record == null || place.day == record.value.day) emptyList() else state.photosAt(placeId)
                        container.repository.write(
                            listOf(Change.put(EntityType.PLACE, tripId, placeId, place)) + moved.map {
                                val takenAt = Dates.onDay(place.day, it.value.takenAt)
                                Change.put(EntityType.PHOTO, tripId, it.id, it.value.copy(day = place.day, takenAt = takenAt))
                            },
                        )
                        // Only once the place is stored: photos cannot belong to nothing.
                        val spot = PhotoPlace(placeId, place.lat, place.lng)
                        container.addPhotos(tripId, me, place.day, added.gallery.map(Uri::parse), spot)
                        added.shots.forEach { container.addCameraPhoto(tripId, me, place.day, File(it), spot) }
                    }
                },
                photos = id?.let { state.photosAt(it) }.orEmpty().map { it.value },
                keepShot = { container.keepFormShot(it).path },
                dropShots = { container.dropFormShots(tripId, me, day, it) },
                onDelete = record?.let { { delete(EntityType.PLACE, it.id) } },
                onClose = close,
                tripDays = tripDays,
            )
        }

        Editor.PHOTO, Editor.ORIGINAL -> {
            val record = state.photos.firstOrNull { it.id == id } ?: return Gone()
            val photo = record.value
            // Read so that the page looks again once an original has been brought.
            container.fetched.collectAsStateWithLifecycle().value
            val file = photo.original?.let { container.images.originalFile(photo.mediaId, it.ext) }
            if (kind == Editor.ORIGINAL && file != null) {
                OriginalViewer(file) { open("${Editor.PHOTO}:${record.id}") }
                return
            }
            // Grows from where it was on the page.
            val origin = remember { container.fresh.takeOrigin() }
            val grown = rememberPlay(origin != null, Motion.PHOTO_OPEN)
            Box(Modifier.graphicsLayer {
                if (origin != null && grown.value < 1f) {
                    transformOrigin = origin
                    scaleX = 0.3f + 0.7f * grown.value
                    scaleY = scaleX
                    alpha = grown.value
                }
            }) {
                PhotoEditor(
                    photo,
                    author = state.membersById[photo.authorId]?.name ?: stringResource(R.string.someone),
                    original = when {
                        file == null -> OriginalState.NONE
                        file.exists() -> OriginalState.PRESENT
                        else -> OriginalState.MISSING
                    },
                    near = near,
                    onViewOriginal = { open("${Editor.ORIGINAL}:${record.id}") },
                    onSaveOriginal = { container.saveOriginal(photo) },
                    onFetchOriginal = if (container.connections.ofTrip(tripId)?.store?.kind.let { it == null || it == Kind.LOCAL }) null else {
                        { container.fetchOriginal(photo) }
                    },
                    onSave = { save(lands = it.day.takeIf { day -> day != photo.day }) { container.repository.put(EntityType.PHOTO, tripId, record.id, it) } },
                    onDelete = { delete(EntityType.PHOTO, record.id) },
                    onClose = close,
                    tripDays = tripDays,
                )
            }
        }

        Editor.CATEGORIES -> CategoriesScreen(
            state,
            onSave = { categoryId, category -> container.put(EntityType.CATEGORY, tripId, categoryId, category) },
            onClose = close,
        )

        Editor.GALLERY -> GalleryScreen(state, { open("${Editor.PHOTO}:$it") }, close)

        Editor.EXPENSE -> {
            val record = state.expenses.firstOrNull { it.id == id }
            if (id != null && record == null) return Gone()
            val initial = record?.value ?: remember { blankExpense() }
            ExpenseEditor(
                state, initial,
                title = stringResource(if (record == null) R.string.new_expense else R.string.edit_expense),
                prefill = Prefill.NONE, hint = null, lookingForHint = false, alreadyConfirmed = false,
                onSave = {
                    save(new(id), it.day.takeIf { day -> day != record?.value?.day }) {
                        saveExpense(id ?: newEntityId, it)
                    }
                },
                onCreate = { created = it },
                rates = container::exchangeRate,
                onDelete = record?.let { { delete(EntityType.EXPENSE, it.id) } },
                onDiscardReceipt = null,
                onClose = close,
            )
        }

        Editor.REVIEW, Editor.BY_HAND -> {
            val reader by container.reader.collectAsStateWithLifecycle()
            // The ticket stays known after someone else confirms it, to warn about duplicates.
            val receipt = state.receipts.firstOrNull { it.id == id } ?: return Gone()
            val base = state.trip.value.baseCurrency
            val notes by container.settings.readingNotes.collectAsStateWithLifecycle()
            val note = notes[receipt.id]?.let(ReadingNote::decode)
            fun proposalOf(it: ReceiptReading) = ReceiptProposal(
                it.merchant, it.date, it.amountMinor, it.currency, it.category, it.suggestedCategory,
                it.items.orEmpty(),
            )
            val pending = remember { state.pending.firstOrNull { it.receipt.id == id } }
            val proposal = remember {
                pending?.proposal?.let(::proposalOf)?.copy(doubtfulTotal = note?.second == true)
            }
            val review = kind == Editor.REVIEW && proposal != null
            val initial = remember {
                val blank = blankExpense().copy(day = receipt.value.day, receiptMediaId = receipt.value.mediaId)
                // A currency nobody has read is left to be chosen, never taken for the trip's.
                if (review) expenseFrom(blank, proposal, base) else blank.copy(currency = "", rateToBase = "")
            }
            var looking by remember { mutableStateOf(!review) }
            val hint by produceState<ReceiptProposal?>(null) {
                if (!review) {
                    val result = container.ocrReader.read(container.images.file(receipt.value.mediaId), base, state.categories)
                    // What the model did make out goes first.
                    value = completed(pending?.partial?.let(::proposalOf), (result as? ReadResult.Read)?.proposal, base)
                    looking = false
                }
            }
            ExpenseEditor(
                state, initial,
                title = stringResource(if (review) R.string.confirm_receipt else R.string.new_expense),
                prefill = if (review) Prefill.AI_PROPOSAL else Prefill.OCR_HINT,
                hint = hint,
                lookingForHint = looking,
                reading = if (review) proposal else hint.takeUnless { looking } ?: ReceiptProposal().takeUnless { looking },
                note = note?.first,
                rates = container::exchangeRate,
                // They arrive after the total, on this phone or from the one that read the ticket.
                incomingLines = if (review) {
                    state.pending.firstOrNull { it.receipt.id == id }?.proposal
                        ?.takeIf { !it.items.isNullOrEmpty() }
                        ?.let { IncomingLines(it.currency ?: base, it.items.orEmpty()) }
                } else {
                    null
                },
                lookingForLines = review && reader.readingLines == receipt.id,
                alreadyConfirmed = state.expenses.any { it.value.receiptMediaId == receipt.value.mediaId },
                onSave = {
                    // Confirming a ticket ends with its stamp.
                    save(listOf(newEntityId, FreshItems.DONE), it.day) { saveExpense(newEntityId, it) }
                },
                suggestedCategory = proposal?.suggestedCategory,
                onCreate = { created = it },
                onDelete = null,
                onDiscardReceipt = { delete(EntityType.RECEIPT, receipt.id) },
                onClose = close,
            )
        }

        else -> Gone()
    }
}

/** "Done", stamped over the page after confirming a ticket. It takes no touches. */
@Composable
private fun DoneStamp(modifier: Modifier) {
    val fresh = LocalFresh.current
    val reduced = LocalReducedMotion.current
    var showing by remember { mutableStateOf(fresh.take(FreshItems.DONE) && !reduced) }
    if (!showing) return
    val progress = rememberPlay(true, Motion.STAMP)
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(Unit) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        delay((Motion.STAMP + Motion.STAMP_HOLD).toLong())
        showing = false
    }
    Text(
        stringResource(R.string.done_stamp),
        style = Type.heading(40), color = Theme.colors.berryAccent,
        modifier = modifier.entering(progress, Entrance.STAMP).graphicsLayer { rotationZ = -8f }
            .background(Theme.colors.card).border(4.dp, Theme.colors.berryAccent).padding(horizontal = 24.dp, vertical = 8.dp),
    )
}
