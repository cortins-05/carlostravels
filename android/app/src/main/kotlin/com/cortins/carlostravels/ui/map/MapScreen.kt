package com.cortins.carlostravels.ui.map

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Stop
import com.cortins.carlostravels.domain.Stops
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.Field
import com.cortins.carlostravels.ui.components.IconAction
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.ScreenTitle
import com.cortins.carlostravels.ui.openInMaps
import com.cortins.carlostravels.ui.theme.DarkColors
import com.cortins.carlostravels.ui.theme.LightColors
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import java.util.Locale

@Composable
fun MapScreen(
    state: TripState,
    modifier: Modifier = Modifier,
    dark: Boolean = false,
    reveal: Boolean = false,
    onRevealed: () -> Unit = {},
) {
    val stops = remember(state) { Stops.of(state) }
    var selectedDay by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val byDay = stops.groupBy { it.day }

    Column(modifier.fillMaxSize()) {
        ScreenTitle(
            stringResource(R.string.map_title),
            if (stops.isEmpty()) {
                stringResource(R.string.map_empty)
            } else {
                stringResource(
                    R.string.map_summary,
                    pluralStringResource(R.plurals.stops, stops.size, stops.size),
                    pluralStringResource(R.plurals.days, byDay.size, byDay.size),
                )
            },
        )
        // The map sits on a slightly crooked sheet of paper; the map itself stays straight.
        Box(Modifier.fillMaxWidth().weight(1.4f).padding(horizontal = 18.dp, vertical = 4.dp)) {
            val frame = (if (dark) DarkColors else LightColors).photoFrame
            Box(Modifier.fillMaxSize().rotate(-0.8f).shadow(8.dp, RectangleShape).background(frame))
            Column(Modifier.fillMaxSize().padding(8.dp)) {
                LocalMapRenderer.current.Render(
                    MapContent(
                        stops = stops,
                        focus = stops.filter { it.day == selectedDay },
                        onStopClick = { selectedDay = it.day },
                        dark = dark,
                        reveal = reveal,
                        onRevealed = onRevealed,
                    ),
                    Modifier.fillMaxWidth().weight(1f).folded(),
                )
                Text(
                    stringResource(R.string.map_attribution),
                    style = Type.small.copy(fontSize = 11.sp),
                    // Printed on the sheet, which stays paper at night: not a colour of the theme.
                    color = Color(0xFF455F59),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(byDay.entries.toList(), key = { it.key }) { (day, ofDay) ->
                DayStops(
                    state, day, ofDay,
                    selected = day == selectedDay,
                    onSelect = { selectedDay = if (selectedDay == day) null else day },
                    onOpen = { openInMaps(context, ofDay.first().lat, ofDay.first().lng) },
                )
            }
        }
    }
}

/**
 * The creases of a map folded in three and then in half, drawn over it. They are only paint:
 * touches and screen readers go straight through, and they are too faint to hide a name.
 */
private fun Modifier.folded(): Modifier = drawWithContent {
    drawContent()
    val line = 1.dp.toPx()
    val shade = Color(0x1416302B)
    val light = Color(0x33FFFFFF)
    for (third in 1..2) {
        val x = size.width * third / 3
        drawRect(shade, Offset(x - line, 0f), Size(line, size.height))
        drawRect(light, Offset(x, 0f), Size(line, size.height))
    }
    val y = size.height / 2
    drawRect(shade, Offset(0f, y - line), Size(size.width, line))
    drawRect(light, Offset(0f, y), Size(size.width, line))
}

@Composable
private fun DayStops(
    state: TripState,
    day: String,
    stops: List<Stop>,
    selected: Boolean,
    onSelect: () -> Unit,
    onOpen: () -> Unit,
) {
    val number = stops.first().dayNumber
    val photos = state.photos.count { it.value.day == day }
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 58.dp).clip(RoundedCornerShape(10.dp))
            .background(if (selected) Theme.colors.sky else Theme.colors.card)
            .clickable(role = Role.Button, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(76.dp).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.day_number, number), style = Type.heading(15), color = Theme.colors.berryAccent)
            Text(Dates.short(day), style = Type.heading(15))
        }
        Box(Modifier.width(2.dp).fillMaxHeight().padding(vertical = 8.dp).background(Theme.colors.dotted))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
            val names = stops.mapNotNull { it.name }.distinct()
            Text(
                if (names.isEmpty()) "${Dates.weekday(day)} ${Dates.short(day).substringAfter(' ')}" else names.joinToString(" · "),
                style = Type.bold.copy(fontSize = 15.sp),
            )
            Text(
                stringResource(
                    R.string.map_counts,
                    pluralStringResource(R.plurals.stops, stops.size, stops.size),
                    pluralStringResource(R.plurals.photos, photos, photos),
                ),
                style = Type.small, color = Theme.colors.muted,
            )
        }
        IconAction(AppIcons.Pin, stringResource(R.string.open_in_maps), onOpen)
    }
}

/** Full screen map to mark one point; coordinates can be typed when the map is unavailable. */
@Composable
fun LocationPicker(
    initial: GeoPoint?,
    near: GeoPoint?,
    onDone: (GeoPoint) -> Unit,
    onClose: () -> Unit,
    dark: Boolean = false,
) {
    var text by rememberSaveable { mutableStateOf(initial?.let(::coordinates).orEmpty()) }
    val point = GeoPoint.parse(text)
    BackHandler(onBack = onClose)
    Column(
        Modifier.fillMaxSize().background(Theme.colors.paper)
            .windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            IconAction(AppIcons.Close, stringResource(R.string.close), onClose)
            Text(stringResource(R.string.pick_title), style = Type.heading(22), modifier = Modifier.padding(start = 8.dp))
        }
        LocalMapRenderer.current.Render(
            MapContent(marker = point, start = initial ?: near, onPick = { text = coordinates(it) }, dark = dark),
            Modifier.fillMaxWidth().weight(1f),
        )
        Text(
            stringResource(R.string.map_attribution), style = Type.small, color = Theme.colors.muted,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Field(text, { text = it }, stringResource(R.string.coordinates), supporting = stringResource(R.string.coordinates_help))
            PrimaryButton(
                stringResource(R.string.use_point),
                onClick = { point?.let(onDone) },
                enabled = point != null,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

fun coordinates(point: GeoPoint): String = String.format(Locale.ROOT, "%.6f, %.6f", point.lat, point.lng)
