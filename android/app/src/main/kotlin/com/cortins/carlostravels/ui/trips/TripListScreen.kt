package com.cortins.carlostravels.ui.trips

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Record
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.EmptyState
import com.cortins.carlostravels.ui.components.IconAction
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.ScreenTitle
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

@Composable
fun TripListScreen(
    trips: List<Record<Trip>>,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onProfile: () -> Unit,
    familyName: String? = null,
    onFamily: () -> Unit = {},
    /** Where the trips are and how far sharing has got; null while they are only here. */
    sharing: String? = null,
    /** Opens the progress screen; set only while something moves or waits. */
    onSharing: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxSize().background(Theme.colors.paper).windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        ScreenTitle(stringResource(R.string.trips_title), null) {
            IconAction(AppIcons.Person, stringResource(R.string.profile), onProfile)
        }
        Text(
            sharing ?: stringResource(R.string.data_only_here),
            style = Type.small, color = Theme.colors.muted,
            modifier = Modifier
                .then(if (onSharing != null) Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onSharing) else Modifier)
                .padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
        )
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (trips.isEmpty()) {
                item {
                    EmptyState(stringResource(R.string.trips_empty_title), stringResource(R.string.trips_empty_text))
                }
            }
            items(trips, key = { it.id }) { trip ->
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Theme.colors.card)
                        .clickable(role = Role.Button) { onOpen(trip.id) }.padding(16.dp),
                ) {
                    Text(trip.value.name, style = Type.heading(22))
                    Text(Dates.range(trip.value.startDate, trip.value.endDate), style = Type.small, color = Theme.colors.muted)
                }
            }
        }
        SecondaryButton(
            familyName?.let { stringResource(R.string.family_named, it) } ?: stringResource(R.string.family_title),
            onClick = onFamily,
            icon = AppIcons.Person,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 16.dp),
        )
        PrimaryButton(
            stringResource(R.string.new_trip),
            onClick = onNew,
            icon = AppIcons.Plus,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(16.dp),
        )
    }
}
