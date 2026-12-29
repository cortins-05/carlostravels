package com.cortins.carlostravels.ui.trip

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cortins.carlostravels.AppContainer
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.ui.components.CalendarDialog
import com.cortins.carlostravels.ui.components.Chips
import com.cortins.carlostravels.ui.components.DayRow
import com.cortins.carlostravels.ui.components.MediaImage
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

/** A photo to ask about: where it is now is in [photo], the date it carries is [said]. */
data class AskedPhoto(val id: String, val photo: Photo, val said: String)

/** Asks about the photos of this trip that were dated outside it, if there are any. */
@Composable
fun PhotoDayQuestions(container: AppContainer, state: TripState) {
    val waiting by container.dayQuestions.collectAsStateWithLifecycle()
    val tripId = state.trip.id
    // Deleted meanwhile: nothing left to ask.
    val asked = waiting.filter { it.tripId == tripId }.mapNotNull { question ->
        state.photos.firstOrNull { it.id == question.photoId }?.let { AskedPhoto(it.id, it.value, question.said) }
    }
    if (asked.isEmpty()) return
    PhotoDayQuestion(
        asked,
        TripState.dateRange(state.trip.value.startDate, state.trip.value.endDate),
        onDays = { container.answerDayQuestions(tripId, it) },
        onClose = { container.dismissDayQuestions(tripId) },
    )
}

/**
 * The photos are already stored: this only moves them. Closing it leaves them where they are.
 * [onDays] receives the day of each photo answered.
 */
@Composable
fun PhotoDayQuestion(
    asked: List<AskedPhoto>,
    tripDays: List<String>,
    onDays: (Map<String, String>) -> Unit,
    onClose: () -> Unit,
) {
    var oneByOne by rememberSaveable { mutableStateOf(false) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    // How many have been answered, to count them one by one.
    var answered by rememberSaveable { mutableStateOf(0) }
    val together = asked.size > 1 && !oneByOne
    val shown = if (together) asked else asked.take(1)
    val current = shown.map { it.photo.day }.distinct().singleOrNull()
    fun choose(day: String) {
        answered += shown.size
        onDays(shown.associate { it.id to day })
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(if (together) R.string.photos_day_title else R.string.photo_day_title)) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (asked.size > 1) {
                    item {
                        val all = stringResource(R.string.photo_day_all)
                        val each = stringResource(R.string.photo_day_each)
                        Chips("", listOf(false, true), { it == oneByOne }, { if (it) each else all }, { oneByOne = it })
                    }
                }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        shown.forEach {
                            Box(Modifier.size(if (shown.size == 1) 144.dp else 96.dp).background(Theme.colors.card).padding(6.dp)) {
                                MediaImage(
                                    it.photo.mediaId, it.photo.caption ?: stringResource(R.string.photo),
                                    Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (oneByOne && answered + asked.size > 1) {
                            Text(
                                stringResource(R.string.photo_day_of, answered + 1, answered + asked.size),
                                style = Type.hand(21), color = Theme.colors.berryAccent,
                            )
                        }
                        val said = shown.map { it.said }.distinct().sorted().map(Dates::full)
                        val dates = if (said.size == 1) said[0] else said.dropLast(1).joinToString() + " y " + said.last()
                        Text(
                            stringResource(if (together) R.string.photos_day_says else R.string.photo_day_says, dates),
                            style = Type.body, color = Theme.colors.ink,
                        )
                        Text(
                            if (current != null && !together) {
                                stringResource(R.string.photo_day_stays, Dates.short(current))
                            } else {
                                stringResource(R.string.photos_day_stay)
                            },
                            style = Type.small, color = Theme.colors.muted,
                        )
                    }
                }
                itemsIndexed(tripDays) { index, day -> DayRow(index + 1, day, day == current) { choose(day) } }
                item {
                    val own = shown.map { it.said }.distinct().singleOrNull()
                    SecondaryButton(
                        if (own == null) {
                            stringResource(R.string.photos_day_own)
                        } else {
                            "${stringResource(R.string.photo_day_own)}: ${Dates.full(own)}"
                        },
                        {
                            answered += shown.size
                            onDays(shown.associate { it.id to it.said })
                        },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { calendar = true }) { Text(stringResource(R.string.other_date)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.photo_day_close)) } },
    )
    if (calendar) {
        CalendarDialog(
            shown.first().said,
            onDay = { calendar = false; choose(it) },
            onDismiss = { calendar = false },
        )
    }
}
