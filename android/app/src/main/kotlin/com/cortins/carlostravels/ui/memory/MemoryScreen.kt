package com.cortins.carlostravels.ui.memory

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Money
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Record
import com.cortins.carlostravels.domain.Stops
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.IconAction
import com.cortins.carlostravels.ui.components.MediaImage
import com.cortins.carlostravels.ui.components.Polaroid
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.rememberProgress
import com.cortins.carlostravels.ui.motion.touchCompletes
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

/** Up to [count] photos taking turns between days, so that the collage covers the whole trip. */
fun highlights(photos: List<Record<Photo>>, count: Int): List<Record<Photo>> {
    val queues = photos.groupBy { it.value.day }.toSortedMap().values.map { ArrayDeque(it) }
    val picked = mutableListOf<Record<Photo>>()
    while (picked.size < count && queues.any { it.isNotEmpty() }) {
        for (queue in queues) {
            if (picked.size < count) queue.removeFirstOrNull()?.let(picked::add)
        }
    }
    return picked.sortedBy { it.value.takenAt }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryScreen(
    state: TripState,
    exportProgress: Int?,
    onShare: () -> Unit,
    onGallery: () -> Unit,
    modifier: Modifier = Modifier,
    /** Drop the photos onto the collage; [onShown] then says it has been done. */
    animate: Boolean = false,
    onShown: () -> Unit = {},
) {
    val collage = highlights(state.photos, 5)
    val play = remember { animate && collage.isNotEmpty() }
    val time = rememberProgress(play, Motion.COLLAGE, linear = true)
    LaunchedEffect(Unit) { if (play) onShown() }
    Column(
        modifier.fillMaxSize().background(Theme.colors.teal).touchCompletes(time)
            .verticalScroll(rememberScrollState()),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 14.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.memory_overline), style = Type.hand(24), color = Theme.colors.sunOnTeal)
                Text(
                    state.trip.value.name,
                    style = Type.heading(40), color = Theme.colors.onFill,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    Dates.range(state.trip.value.startDate, state.trip.value.endDate),
                    style = Type.small, color = Theme.colors.onFill,
                )
            }
            Box(Modifier.padding(top = 4.dp).size(48.dp).background(Theme.colors.card, CircleShape)) {
                IconAction(AppIcons.Share, stringResource(R.string.share_memory), { if (exportProgress == null) onShare() })
            }
        }
        if (exportProgress != null) {
            Text(
                stringResource(R.string.exporting, exportProgress),
                style = Type.bold, color = Theme.colors.sunOnTeal,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }
        if (collage.isEmpty()) {
            Text(
                stringResource(R.string.memory_empty),
                style = Type.hand(26), color = Theme.colors.onFill,
                modifier = Modifier.padding(32.dp),
            )
        } else {
            val widths = listOf(1.4f to 1f, 1f to 1f, 1.1f to 1f)
            val rotations = listOf(-4f, 5f, 3f, -3f, -4f, -2f)
            collage.chunked(2).forEachIndexed { row, pair ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pair.forEachIndexed { column, photo ->
                        val large = (row + column) % 2 == 0
                        val caption = photo.value.caption ?: listOfNotNull(
                            Dates.short(photo.value.day).substringBefore(' '),
                            state.dayPlace(photo.value.day),
                        ).joinToString(" · ")
                        val order = row * 2 + column
                        val starts = order * (Motion.COLLAGE - Motion.COLLAGE_DROP) / (collage.size - 1).coerceAtLeast(1)
                        Polaroid(
                            mediaId = photo.value.mediaId,
                            caption = caption,
                            description = caption,
                            rotation = rotations[(row * 2 + column) % rotations.size],
                            taped = large,
                            imageHeight = if (large) 118.dp else 100.dp,
                            modifier = Modifier
                                .weight(if (column == 0) widths[row % 3].first else widths[row % 3].second)
                                .graphicsLayer {
                                    val own = ((time.value * Motion.COLLAGE - starts) / Motion.COLLAGE_DROP).coerceIn(0f, 1f)
                                    if (own < 1f) {
                                        translationY = (Motion.bounce.transform(own) - 1f) * 60.dp.toPx()
                                        alpha = (own * 3f).coerceAtMost(1f)
                                    }
                                }
                                .padding(top = if (column == 1 && row % 2 == 0) 0.dp else if (column == 1) 24.dp else 6.dp),
                        )
                    }
                    if (pair.size == 1) {
                        Box(Modifier.weight(1f).align(Alignment.CenterVertically), Alignment.Center) {
                            SeePhotos(state.photos.size, onGallery)
                        }
                    }
                }
            }
            // With an even number of highlights there is no free corner for the button.
            if (collage.size % 2 == 0) {
                SeePhotos(state.photos.size, onGallery, Modifier.align(Alignment.End).padding(horizontal = 20.dp, vertical = 6.dp))
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp)
                .clip(RoundedCornerShape(12.dp)).background(Theme.colors.card).padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceAround,
        ) {
            val base = state.trip.value.baseCurrency
            Stat(Stops.of(state).size.toString(), stringResource(R.string.stat_places))
            Stat(state.days.size.toString(), stringResource(R.string.stat_days))
            Stat(
                Money.format(state.totals.totalMinor, base),
                state.totals.perPersonMinor?.let { stringResource(R.string.each_one, Money.format(it, base)) }
                    ?: stringResource(R.string.stat_total),
            )
        }
    }
}

@Composable
private fun SeePhotos(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PrimaryButton(
        pluralStringResource(R.plurals.see_photos, count, count),
        onClick = onClick,
        color = Theme.colors.sun,
        contentColor = Theme.colors.onSun,
        modifier = modifier,
    )
}

@Composable
private fun Stat(value: String, label: String) {
    Column(Modifier.padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = Type.heading(24))
        Text(label, style = Type.small)
    }
}

@Composable
fun GalleryScreen(state: TripState, onOpen: (String) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().background(Theme.colors.paper).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            IconAction(AppIcons.Close, stringResource(R.string.close), onClose)
            Text(stringResource(R.string.gallery_title), style = Type.heading(22), modifier = Modifier.padding(start = 8.dp))
        }
        LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.fillMaxSize()) {
            items(state.photos, key = { it.id }) { photo ->
                val description = photo.value.caption
                    ?: stringResource(R.string.photo_of, state.membersById[photo.value.authorId]?.name.orEmpty())
                Box(Modifier.padding(2.dp).clickable(role = Role.Button) { onOpen(photo.id) }) {
                    MediaImage(
                        photo.value.mediaId, description,
                        Modifier.fillMaxWidth().size(120.dp), contentScale = ContentScale.Crop,
                    )
                }
            }
        }
    }
}
