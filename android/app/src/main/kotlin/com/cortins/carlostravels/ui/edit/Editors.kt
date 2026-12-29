package com.cortins.carlostravels.ui.edit

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import java.io.File
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Place
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.DateField
import com.cortins.carlostravels.ui.components.EditorScreen
import com.cortins.carlostravels.ui.components.Field
import com.cortins.carlostravels.ui.components.MediaImage
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.components.discardGuard
import com.cortins.carlostravels.ui.map.CurrentLocation
import com.cortins.carlostravels.ui.map.GeoPoint
import com.cortins.carlostravels.ui.map.LocalCurrentLocation
import com.cortins.carlostravels.ui.map.LocationPicker
import com.cortins.carlostravels.ui.map.coordinates
import com.cortins.carlostravels.ui.openInMaps
import com.cortins.carlostravels.ui.theme.LocalDarkTheme
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

@Composable
fun NoteEditor(
    initial: Note,
    editing: Boolean,
    onSave: (Note) -> Unit,
    onDelete: (() -> Unit)?,
    onClose: () -> Unit,
    tripDays: List<String> = emptyList(),
) {
    var text by rememberSaveable { mutableStateOf(initial.text) }
    var day by rememberSaveable { mutableStateOf(initial.day) }
    val close = discardGuard(text != initial.text || day != initial.day, onClose)
    BackHandler(onBack = close)
    EditorScreen(stringResource(if (editing) R.string.edit_note else R.string.new_note), close, onDelete) {
        Field(text, { text = it.take(2000) }, stringResource(R.string.note_text), singleLine = false)
        DateField(stringResource(R.string.day), day, { day = it }, tripDays = tripDays)
        PrimaryButton(
            stringResource(R.string.save),
            onClick = {
                val createdAt = if (day == initial.day) initial.createdAt else Dates.onDay(day, initial.createdAt)
                onSave(initial.copy(text = text.trim(), day = day, createdAt = createdAt))
            },
            enabled = text.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** How the search for the phone's own position is going. */
private enum class Locating { IDLE, WANTED, SEARCHING, FOUND, REFUSED, FAILED }

/** A place being written; [initial] has NaN coordinates until a point is chosen. A new one suggests where the phone is. */
@Composable
fun PlaceEditor(
    initial: Place,
    editing: Boolean,
    near: GeoPoint?,
    onSave: (Place, PickedPhotos) -> Unit,
    onDelete: (() -> Unit)?,
    onClose: () -> Unit,
    /** The photos it already has. */
    photos: List<Photo> = emptyList(),
    /** Puts a shot just taken somewhere safe and says where. */
    keepShot: (File) -> String = { it.path },
    /** Shots of a form that is left without them. */
    dropShots: (List<String>) -> Unit = {},
    tripDays: List<String> = emptyList(),
) {
    var added by rememberSaveable(stateSaver = PickedPhotos.saver) { mutableStateOf(PickedPhotos()) }
    var name by rememberSaveable { mutableStateOf(initial.name) }
    var comment by rememberSaveable { mutableStateOf(initial.comment.orEmpty()) }
    var day by rememberSaveable { mutableStateOf(initial.day) }
    var position by rememberSaveable {
        mutableStateOf(GeoPoint(initial.lat, initial.lng).takeIf { it.isValid }?.let(::coordinates).orEmpty())
    }
    // What the form offered by itself: leaving without touching it is not discarding anything.
    var startPosition by rememberSaveable { mutableStateOf(position) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val point = GeoPoint.parse(position)
    val context = LocalContext.current
    val here = LocalCurrentLocation.current
    var locating by rememberSaveable {
        mutableStateOf(if (here != null && !editing && position.isEmpty()) Locating.WANTED else Locating.IDLE)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answer ->
        locating = if (answer.values.any { it }) Locating.SEARCHING else Locating.REFUSED
    }
    LaunchedEffect(locating) {
        when {
            here == null -> Unit
            locating == Locating.WANTED && here.allowed() -> locating = Locating.SEARCHING
            locating == Locating.WANTED -> {
                // Asked once: a rotation while the system's question is up must not ask again.
                locating = Locating.IDLE
                permission.launch(CurrentLocation.permissions)
            }
            locating == Locating.SEARCHING -> {
                val before = position
                val found = here.find()
                // Not behind the back of someone who is choosing on the map.
                snapshotFlow { picking }.first { !it }
                when {
                    position != before -> locating = Locating.IDLE // The person chose meanwhile.
                    found == null -> locating = Locating.FAILED
                    else -> {
                        if (before == startPosition && !editing) startPosition = coordinates(found)
                        position = coordinates(found)
                        locating = Locating.FOUND
                    }
                }
            }
        }
    }

    if (picking) {
        LocationPicker(
            point, near, { position = coordinates(it); picking = false; locating = Locating.IDLE }, { picking = false },
            dark = LocalDarkTheme.current,
        )
        return
    }
    val close = discardGuard(
        name != initial.name || comment != initial.comment.orEmpty() || day != initial.day || position != startPosition ||
            !added.isEmpty,
        { dropShots(added.shots); onClose() },
    )
    BackHandler(onBack = close)
    val delete = onDelete?.let { { dropShots(added.shots); it() } }
    EditorScreen(stringResource(if (editing) R.string.edit_place else R.string.new_place), close, delete) {
        Field(name, { name = it.take(80) }, stringResource(R.string.place_name))
        Text(
            when {
                locating == Locating.SEARCHING -> stringResource(R.string.location_searching)
                locating == Locating.REFUSED -> stringResource(R.string.location_refused)
                locating == Locating.FAILED -> stringResource(R.string.location_failed)
                point == null -> stringResource(R.string.location_missing)
                locating == Locating.FOUND -> stringResource(R.string.location_here, position)
                else -> stringResource(R.string.location_set, position)
            },
            style = Type.small, color = Theme.colors.muted,
        )
        SecondaryButton(
            stringResource(if (point == null) R.string.pick_on_map else R.string.change_on_map),
            { picking = true }, icon = AppIcons.Pin,
        )
        if (here != null && locating != Locating.FOUND) {
            SecondaryButton(
                stringResource(R.string.use_my_location), { locating = Locating.WANTED },
                enabled = locating != Locating.SEARCHING,
            )
        }
        if (point != null) {
            SecondaryButton(stringResource(R.string.open_in_maps), { openInMaps(context, point.lat, point.lng) })
        }
        Field(comment, { comment = it.take(500) }, stringResource(R.string.place_comment))
        PlacePhotos(photos, added, keepShot, dropShots) { added = it }
        DateField(stringResource(R.string.day), day, { day = it }, tripDays = tripDays)
        PrimaryButton(
            stringResource(R.string.save),
            onClick = {
                val at = point ?: return@PrimaryButton
                val visitedAt = if (day == initial.day) initial.visitedAt else Dates.onDay(day, initial.visitedAt)
                onSave(
                    initial.copy(
                        name = name.trim(), lat = at.lat, lng = at.lng, day = day, visitedAt = visitedAt,
                        comment = comment.trim().ifEmpty { null },
                    ),
                    added,
                )
            },
            enabled = name.isNotBlank() && point != null,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** What this phone has of a photo's original. */
enum class OriginalState { NONE, MISSING, PRESENT }

@Composable
fun PhotoEditor(
    initial: Photo,
    author: String,
    original: OriginalState,
    near: GeoPoint?,
    onViewOriginal: () -> Unit,
    onSaveOriginal: () -> Unit,
    onSave: (Photo) -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    /** Brings the original from where the family shares; null when this phone shares with nobody. */
    onFetchOriginal: (() -> Unit)? = null,
    tripDays: List<String> = emptyList(),
) {
    var caption by rememberSaveable { mutableStateOf(initial.caption.orEmpty()) }
    var day by rememberSaveable { mutableStateOf(initial.day) }
    val startPosition = run {
        val lat = initial.lat
        val lng = initial.lng
        if (lat != null && lng != null) coordinates(GeoPoint(lat, lng)) else ""
    }
    var position by rememberSaveable { mutableStateOf(startPosition) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val point = GeoPoint.parse(position)
    val context = LocalContext.current

    if (picking) {
        LocationPicker(point, near, { position = coordinates(it); picking = false }, { picking = false }, dark = LocalDarkTheme.current)
        return
    }
    val close = discardGuard(
        caption != initial.caption.orEmpty() || day != initial.day || position != startPosition,
        onClose,
    )
    BackHandler(onBack = close)
    EditorScreen(stringResource(R.string.photo), close, onDelete) {
        // Above the picture: a photo on the wrong day is put right as soon as it is opened.
        DateField(stringResource(R.string.day), day, { day = it }, tripDays = tripDays)
        val ratio = if (initial.width > 0 && initial.height > 0) initial.width.toFloat() / initial.height else 1f
        MediaImage(
            initial.mediaId,
            initial.caption ?: stringResource(R.string.photo_of, author),
            Modifier.fillMaxWidth().aspectRatio(ratio.coerceIn(0.6f, 2f)),
            full = true,
            contentScale = ContentScale.Fit,
        )
        Text(
            "$author · ${Dates.time(initial.takenAt)}",
            style = Type.small, color = Theme.colors.muted,
        )
        when (original) {
            OriginalState.PRESENT -> {
                SecondaryButton(stringResource(R.string.view_original), onViewOriginal, icon = AppIcons.Image)
                SecondaryButton(stringResource(R.string.save_original), onSaveOriginal)
                initial.original?.let {
                    val size = android.text.format.Formatter.formatShortFileSize(context, it.bytes)
                    Text(
                        stringResource(R.string.original_info, "${it.ext.uppercase()} · $size"),
                        style = Type.small, color = Theme.colors.muted,
                    )
                }
            }
            OriginalState.MISSING -> {
                Text(stringResource(R.string.original_missing), style = Type.small, color = Theme.colors.muted)
                onFetchOriginal?.let { SecondaryButton(stringResource(R.string.original_fetch), it) }
            }
            OriginalState.NONE -> Text(stringResource(R.string.original_none), style = Type.small, color = Theme.colors.muted)
        }
        Field(caption, { caption = it.take(120) }, stringResource(R.string.caption), capitalization = KeyboardCapitalization.Sentences)
        if (point == null) {
            Text(stringResource(R.string.no_location), style = Type.small, color = Theme.colors.muted)
            SecondaryButton(stringResource(R.string.add_location), { picking = true }, icon = AppIcons.Pin)
        } else {
            Text(stringResource(R.string.location_set, position), style = Type.small, color = Theme.colors.muted)
            SecondaryButton(stringResource(R.string.change_on_map), { picking = true }, icon = AppIcons.Pin)
            SecondaryButton(stringResource(R.string.open_in_maps), { openInMaps(context, point.lat, point.lng) })
            SecondaryButton(stringResource(R.string.remove_location), { position = "" })
        }
        PrimaryButton(
            stringResource(R.string.save),
            onClick = {
                onSave(
                    initial.copy(
                        caption = caption.trim().ifEmpty { null },
                        day = day,
                        takenAt = if (day == initial.day) initial.takenAt else Dates.onDay(day, initial.takenAt),
                        lat = point?.lat,
                        lng = point?.lng,
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
