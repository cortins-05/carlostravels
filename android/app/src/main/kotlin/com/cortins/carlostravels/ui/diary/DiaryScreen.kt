package com.cortins.carlostravels.ui.diary

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Ledger
import com.cortins.carlostravels.domain.Money
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Record
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.EmptyState
import com.cortins.carlostravels.ui.components.IconAction
import com.cortins.carlostravels.ui.components.Polaroid
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.ScreenTitle
import com.cortins.carlostravels.ui.components.atMostShare
import com.cortins.carlostravels.ui.components.dashedCircle
import com.cortins.carlostravels.ui.motion.Entrance
import com.cortins.carlostravels.ui.motion.LocalFresh
import com.cortins.carlostravels.ui.motion.LocalReducedMotion
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.entering
import com.cortins.carlostravels.ui.motion.entrance
import com.cortins.carlostravels.ui.motion.pageTurn
import com.cortins.carlostravels.ui.motion.rememberEntrance
import com.cortins.carlostravels.ui.theme.OnSun
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first

class DiaryActions(
    val selectDay: (String) -> Unit = {},
    val openPhoto: (String) -> Unit = {},
    val openNote: (String) -> Unit = {},
    val openPlace: (String) -> Unit = {},
    val openExpense: (String) -> Unit = {},
    val add: () -> Unit = {},
    val allTrips: () -> Unit = {},
    val editTrip: () -> Unit = {},
)

fun travellers(state: TripState): String {
    val names = state.members.map { it.value.name }
    return when {
        names.size <= 1 -> names.joinToString()
        else -> names.dropLast(1).joinToString() + " y " + names.last()
    }
}

@Composable
fun DiaryScreen(state: TripState, day: String, actions: DiaryActions, modifier: Modifier = Modifier) {
    val days = state.days.ifEmpty { listOf(day) }

    Column(modifier.fillMaxSize()) {
        ScreenTitle(
            state.trip.value.name,
            listOf(Dates.range(state.trip.value.startDate, state.trip.value.endDate), travellers(state))
                .filter { it.isNotEmpty() }.joinToString(" · "),
            size = 30,
            maxLines = 2,
        ) {
            IconAction(AppIcons.Pencil, stringResource(R.string.edit_trip), actions.editTrip)
            IconAction(AppIcons.Back, stringResource(R.string.all_trips), actions.allTrips)
        }
        DayTabs(state, day, actions.selectDay)
        DayPages(days, day, actions.selectDay, Modifier.weight(1f).fillMaxWidth()) {
            DayPage(state, it, days, actions)
        }
        PrimaryButton(
            stringResource(R.string.add_to_diary),
            onClick = actions.add,
            icon = AppIcons.Plus,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
        )
    }
}

/**
 * The days as the pages of a notebook: they turn under the finger. A day chosen elsewhere (a tab,
 * something added or moved) is shown at once, with the page motion of the app.
 */
@Composable
private fun DayPages(
    days: List<String>,
    day: String,
    onDay: (String) -> Unit,
    modifier: Modifier,
    page: @Composable (String) -> Unit,
) {
    val pager = rememberPagerState(initialPage = days.indexOf(day).coerceAtLeast(0)) { days.size }
    val reduced = LocalReducedMotion.current
    // The day the pages and the rest of the screen last agreed on.
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    val turn = remember { Animatable(0f) }
    // Not left to the pager: it forgets the pages out of sight when the screen is saved.
    val places = rememberSaveableStateHolder()
    val currentDays by rememberUpdatedState(days)
    val select by rememberUpdatedState(onDay)

    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.drop(1).collect { settled ->
            val now = currentDays.getOrNull(settled)
            if (now != null && now != shown) {
                shown = now
                select(now)
            }
        }
    }
    LaunchedEffect(day, days) {
        turn.snapTo(0f)
        val target = days.indexOf(day)
        if (target < 0) return@LaunchedEffect
        val before = shown
        shown = day
        // A swipe already brought its page, and the finger may be turning the next one.
        if (target == pager.currentPage || (day == before && pager.isScrollInProgress)) return@LaunchedEffect
        pager.scrollToPage(target)
        if (!reduced && before != null && before != day) {
            turn.snapTo(if (day > before) 1f else -1f)
            turn.animateTo(0f, tween(Motion.PAGE, easing = Motion.smooth))
        }
    }
    HorizontalPager(
        pager,
        modifier.pageTurn(turn),
        key = { days[it] },
        userScrollEnabled = days.size > 1,
        flingBehavior = PagerDefaults.flingBehavior(
            pager,
            snapAnimationSpec = if (reduced) snap() else tween(Motion.PAGE, easing = Motion.smooth),
        ),
        verticalAlignment = Alignment.Top,
    ) { places.SaveableStateProvider(days[it]) { page(days[it]) } }
}

/** One day. It keeps its own place in the scroll. */
@Composable
private fun DayPage(state: TripState, day: String, days: List<String>, actions: DiaryActions) {
    val index = days.indexOf(day).coerceAtLeast(0)
    val ofDay = state.photos.filter { it.value.day == day }
    // Those of a place are shown with it.
    val photos = ofDay.filter { state.placeOf(it.value) == null }
    val ofPlaces = ofDay.groupBy { state.placeOf(it.value) }
    val notes = state.notes.filter { it.value.day == day }
    val places = state.places.filter { it.value.day == day }
    val expenses = state.expenses.filter { it.value.day == day }
    val someone = stringResource(R.string.someone)
    fun name(id: String) = state.membersById[id]?.name ?: someone

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "heading") { DayHeading(state, day, days, actions.selectDay) }
        if (photos.isEmpty() && notes.isEmpty() && places.isEmpty() && expenses.isEmpty()) {
            item(key = "empty") {
                EmptyState(stringResource(R.string.diary_empty_title), stringResource(R.string.diary_empty_text))
            }
        }
        if (photos.isNotEmpty()) {
            // The first row of the collage: one big print and one small.
            item(key = "lead") {
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PhotoPrint(photos[0], ::name, actions.openPhoto, Modifier.weight(1.6f), -2.5f, true, 164)
                    if (photos.size > 1) {
                        PhotoPrint(photos[1], ::name, actions.openPhoto, Modifier.weight(1f).padding(top = 32.dp), 4f, true, 116)
                    }
                }
            }
        }
        val firstNote = notes.firstOrNull()
        val third = photos.getOrNull(2)
        if (firstNote != null || third != null) {
            item(key = "note-row") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (firstNote != null) {
                        NoteCard(firstNote, name(firstNote.value.authorId), actions.openNote, Modifier.weight(1.25f))
                    }
                    if (third != null) {
                        PhotoPrint(third, ::name, actions.openPhoto, Modifier.weight(1f), 3f, false, 104)
                    } else {
                        Box(Modifier.weight(0.4f))
                    }
                }
            }
        }
        items(photos.drop(3).chunked(2), key = { it.first().id }) { pair ->
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEachIndexed { i, photo ->
                    PhotoPrint(photo, ::name, actions.openPhoto, Modifier.weight(1f), if (i == 0) -2f else 2.5f, false, 120)
                }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
        items(notes.drop(1), key = { it.id }) { note ->
            NoteCard(note, name(note.value.authorId), actions.openNote, Modifier.fillMaxWidth())
        }
        items(places, key = { it.id }) { place ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    Modifier.fillMaxWidth().entrance(place.id, Entrance.STAMP).heightIn(min = 66.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Theme.colors.card).border(2.dp, Theme.colors.tealAccent, RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button) { actions.openPlace(place.id) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(44.dp).rotate(-10f).dashedCircle(Theme.colors.tealAccent), contentAlignment = Alignment.Center) {
                        Icon(AppIcons.Pin, null, Modifier.size(22.dp), tint = Theme.colors.tealAccent)
                    }
                    Column {
                        Text(place.value.name, style = Type.bold)
                        Text(
                            stringResource(R.string.place_by, name(place.value.authorId), Dates.time(place.value.visitedAt)),
                            style = Type.small, color = Theme.colors.muted,
                        )
                        place.value.comment?.let { Text(it, style = Type.body) }
                    }
                }
                ofPlaces[place.id].orEmpty().chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        pair.forEachIndexed { i, photo ->
                            PhotoPrint(photo, ::name, actions.openPhoto, Modifier.weight(1f), if (i == 0) -2f else 2.5f, i == 0, 120)
                        }
                        if (pair.size == 1) Box(Modifier.weight(1f))
                    }
                }
            }
        }
        items(expenses, key = { it.id }) { expense ->
            Row(
                Modifier.fillMaxWidth().entrance(expense.id, Entrance.TICKET).height(IntrinsicSize.Min)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Theme.colors.sky).clickable(role = Role.Button) { actions.openExpense(expense.id) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(expense.value.title, style = Type.bold)
                    Text(
                        stringResource(R.string.paid_by_shared, name(expense.value.payerId), expense.value.participantIds.size),
                        style = Type.small, color = Theme.colors.muted,
                    )
                }
                Box(Modifier.width(2.dp).fillMaxHeight().background(Theme.colors.dotted))
                val base = state.trip.value.baseCurrency
                Text(
                    Ledger.baseAmount(expense.value, base)?.let { Money.format(it, base) }
                        ?: stringResource(R.string.amount_unconvertible),
                    style = Type.heading(23),
                    textAlign = TextAlign.End,
                    modifier = Modifier.atMostShare(0.6f),
                )
            }
        }
    }
}

@Composable
private fun DayTabs(state: TripState, selected: String, onSelect: (String) -> Unit) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val reduced = LocalReducedMotion.current
    var placed by remember { mutableStateOf(false) }
    // The chosen day is always in sight, also when it was reached by turning pages.
    LaunchedEffect(selected, state.days) {
        val index = state.days.indexOf(selected)
        if (index < 0) return@LaunchedEffect
        val width = snapshotFlow { scroll.viewportSize }.first { it > 0 }
        val centre = with(density) { (20.dp + (82.dp * scale + 6.dp) * index + 41.dp * scale).roundToPx() }
        val target = (centre - width / 2).coerceAtLeast(0)
        if (reduced || !placed) scroll.scrollTo(target) else scroll.animateScrollTo(target, tween(Motion.PAGE, easing = Motion.smooth))
        placed = true
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        state.days.forEachIndexed { index, day ->
            val active = day == selected
            Column(
                Modifier.width(82.dp * scale)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                    .background(if (active) Theme.colors.paper else Theme.colors.tabIdle)
                    .selectable(selected = active, role = Role.Tab) { onSelect(day) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(Dates.short(day), style = Type.bold.copy(fontSize = 15.sp), modifier = Modifier.padding(top = 4.dp))
                Text(
                    state.dayPlace(day) ?: stringResource(R.string.day_number, index + 1),
                    style = Type.small.copy(fontSize = 12.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
                Box(Modifier.padding(top = 3.dp).height(3.dp).fillMaxWidth().background(if (active) Theme.colors.berryAccent else Theme.colors.tabIdle))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayHeading(state: TripState, day: String, days: List<String>, onDay: (String) -> Unit) {
    val index = days.indexOf(day).coerceAtLeast(0)
    // For a screen reader: the other days from where it is reading, without going back to the tabs.
    val turns = listOfNotNull(
        days.getOrNull(index - 1)?.let { stringResource(R.string.previous_day) to it },
        days.getOrNull(index + 1)?.let { stringResource(R.string.next_day) to it },
    ).map { (label, other) -> CustomAccessibilityAction(label) { onDay(other); true } }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        val place = state.dayPlace(day)
        Text(
            if (place != null) {
                stringResource(R.string.day_in, Dates.weekday(day), place)
            } else {
                "${Dates.weekday(day)} ${Dates.short(day).substringAfter(' ')}"
            },
            style = Type.heading(24),
            modifier = Modifier.semantics {
                heading()
                customActions = turns
            },
        )
        Text(
            stringResource(R.string.page_of, index + 1, days.size),
            style = Type.hand(21),
            color = Theme.colors.berryAccent,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
    }
}

@Composable
private fun PhotoPrint(
    photo: Record<Photo>,
    name: (String) -> String,
    onOpen: (String) -> Unit,
    modifier: Modifier,
    rotation: Float,
    taped: Boolean,
    height: Int,
) {
    val author = name(photo.value.authorId)
    val fresh = LocalFresh.current
    val drop = rememberEntrance(photo.id, Entrance.PHOTO)
    var centre by remember { mutableStateOf(TransformOrigin.Center) }
    val window = LocalWindowInfo.current
    Polaroid(
        mediaId = photo.value.mediaId,
        caption = photo.value.caption?.let { stringResource(R.string.photo_caption_line, it, author) } ?: author,
        description = photo.value.caption ?: stringResource(R.string.photo_of, author),
        modifier = modifier.entering(drop, Entrance.PHOTO).onGloballyPositioned {
            val middle = it.boundsInWindow().center
            val size = window.containerSize
            if (size.width > 0 && size.height > 0) {
                centre = TransformOrigin(middle.x / size.width, middle.y / size.height)
            }
        },
        // The tape goes on once the photo has landed.
        tapeAlpha = { ((drop.value - 0.75f) * 4f).coerceIn(0f, 1f) },
        rotation = rotation,
        taped = taped,
        imageHeight = height.dp,
        onClick = {
            fresh.photoOrigin = centre
            onOpen(photo.id)
        },
    )
}

@Composable
private fun NoteCard(note: Record<Note>, author: String, onOpen: (String) -> Unit, modifier: Modifier) {
    OnSun {
        Column(
            modifier.entrance(note.id, Entrance.NOTE).rotate(-1.5f).background(Theme.colors.sun)
                .clickable(role = Role.Button) { onOpen(note.id) }
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Text(note.value.text, style = Type.hand(22))
            Text(
                stringResource(R.string.note_by, author, Dates.time(note.value.createdAt)),
                style = Type.small, color = Theme.colors.onSunMuted,
            )
        }
    }
}
