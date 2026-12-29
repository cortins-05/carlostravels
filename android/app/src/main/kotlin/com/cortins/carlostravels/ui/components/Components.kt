package com.cortins.carlostravels.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Member
import com.cortins.carlostravels.ui.motion.pressable
import com.cortins.carlostravels.ui.theme.Palette
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Composable
fun ScreenTitle(
    title: String,
    subtitle: String?,
    modifier: Modifier = Modifier,
    size: Int = 32,
    /** For text the person wrote: a long one must not push the screen's content out of sight. */
    maxLines: Int = Int.MAX_VALUE,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(
                title, style = Type.heading(size), color = Theme.colors.ink,
                maxLines = maxLines, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            if (subtitle != null) {
                Text(
                    subtitle, style = Type.small.copy(fontSize = Type.bold.fontSize * 0.9f), color = Theme.colors.muted,
                    maxLines = maxLines, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

@Composable
fun IconAction(icon: ImageVector, description: String, onClick: () -> Unit, tint: Color = Theme.colors.tealAccent) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) { Icon(icon, description, tint = tint) }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    color: Color = Theme.colors.berry,
    contentColor: Color = Theme.colors.onFill,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier.pressable(interaction).heightIn(min = 50.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = contentColor),
    ) {
        if (icon != null) {
            Icon(icon, null)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Type.bold, textAlign = TextAlign.Center)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier.pressable(interaction).heightIn(min = 48.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Theme.colors.tealAccent),
        border = BorderStroke(2.dp, Theme.colors.tealAccent),
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Type.bold, textAlign = TextAlign.Center)
    }
}

/** A white photo print with a handwritten caption, slightly tilted and sometimes taped. */
@Composable
fun Polaroid(
    mediaId: String,
    caption: String,
    description: String,
    modifier: Modifier = Modifier,
    rotation: Float = 0f,
    taped: Boolean = false,
    imageHeight: Dp = 120.dp,
    captionSize: Int = 19,
    onClick: (() -> Unit)? = null,
    tapeAlpha: () -> Float = { 1f },
) {
    Box(modifier.rotate(rotation)) {
        Column(
            Modifier.shadow(6.dp, RectangleShape)
                .background(Theme.colors.photoFrame)
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .padding(start = 7.dp, end = 7.dp, top = 7.dp, bottom = 2.dp),
        ) {
            MediaImage(mediaId, description, Modifier.fillMaxWidth().height(imageHeight))
            Text(
                caption,
                style = Type.hand(captionSize),
                color = Theme.colors.onPhotoFrame,
                maxLines = 2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (taped) {
            Box(
                Modifier.align(Alignment.TopCenter).offset(y = (-9).dp).graphicsLayer { alpha = tapeAlpha() }.rotate(-4f)
                    .size(64.dp, 19.dp).background(Theme.colors.sun.copy(alpha = 0.9f)),
            )
        }
    }
}

@Composable
fun EmptyState(title: String, text: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = Type.heading(22), color = Theme.colors.ink, textAlign = TextAlign.Center)
        Text(text, style = Type.body, color = Theme.colors.muted, textAlign = TextAlign.Center)
    }
}

/** A full screen form that scrolls above the keyboard. */
@Composable
fun EditorScreen(
    title: String,
    onClose: () -> Unit,
    onDelete: (() -> Unit)? = null,
    deleteText: String = stringResource(R.string.delete_confirm_text),
    content: @Composable ColumnScope.() -> Unit,
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(Theme.colors.paper)
            .windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(AppIcons.Close, stringResource(R.string.close), onClose)
            Text(
                title,
                style = Type.heading(24),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
            )
            if (onDelete != null) {
                IconAction(AppIcons.Trash, stringResource(R.string.delete), { confirming = true }, Theme.colors.berryAccent)
            }
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
    if (confirming && onDelete != null) {
        ConfirmDialog(
            title = stringResource(R.string.delete_confirm_title),
            text = deleteText,
            confirm = stringResource(R.string.delete),
            onConfirm = { confirming = false; onDelete() },
            onDismiss = { confirming = false },
        )
    }
}

/**
 * What closing a form does: at once when nothing was changed, after asking when something would be
 * lost. Use the result both for the close button and for the back gesture.
 */
@Composable
fun discardGuard(dirty: Boolean, onClose: () -> Unit): () -> Unit {
    var asking by rememberSaveable { mutableStateOf(false) }
    val changed by rememberUpdatedState(dirty)
    val close by rememberUpdatedState(onClose)
    if (asking) {
        ConfirmDialog(
            stringResource(R.string.discard_changes_title), stringResource(R.string.discard_changes_text),
            stringResource(R.string.discard_changes), { asking = false; close() }, { asking = false },
        )
    }
    return remember { { if (changed) asking = true else close() } }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun Field(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    supporting: String? = null,
    keyboard: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
) {
    val help = error ?: supporting
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = modifier.fillMaxWidth(),
        isError = error != null,
        supportingText = help?.let { { Text(it) } },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 4,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = capitalization),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Chips(
    label: String,
    options: List<T>,
    selected: (T) -> Boolean,
    text: @Composable (T) -> String,
    onClick: (T) -> Unit,
    leading: (@Composable (T) -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = Type.small, color = Theme.colors.muted)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = selected(option),
                    onClick = { onClick(option) },
                    label = { Text(text(option), style = Type.small) },
                    leadingIcon = leading?.let { { it(option) } },
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = chipColors(),
                    border = chipBorder(selected(option)),
                )
            }
        }
    }
}

/** A chosen chip is filled with teal. */
@Composable
fun chipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = Theme.colors.teal,
    selectedLabelColor = Theme.colors.onFill,
)

/** By day, Material's own hairline; by night a border that can be seen, light around the chosen one. */
@Composable
fun chipBorder(selected: Boolean) = if (Theme.colors.dark) {
    BorderStroke(1.dp, if (selected) Theme.colors.selectedRing else Theme.colors.controlBorder)
} else {
    FilterChipDefaults.filterChipBorder(enabled = true, selected = selected)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColorPicker(selected: String, onSelect: (String) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Palette.members.forEachIndexed { index, hex ->
            val description = stringResource(R.string.color_option, index + 1)
            Box(
                Modifier.size(52.dp)
                    // Announces which colour is selected, not only draws the ring.
                    .selectable(selected = hex == selected, role = Role.RadioButton) { onSelect(hex) }
                    .semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(40.dp).background(Palette.parse(hex), CircleShape)
                        .border(
                            if (hex == selected) 4.dp else 1.dp,
                            when {
                                hex == selected -> Theme.colors.sun
                                Theme.colors.dark -> Theme.colors.memberRing
                                else -> Color.Transparent
                            },
                            CircleShape,
                        ),
                )
            }
        }
    }
}

/**
 * A calendar day as a button to change it. With [tripDays] those are offered first, and any other
 * date after; without them it opens the calendar at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(
    label: String,
    day: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    tripDays: List<String> = emptyList(),
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(
        onClick = { if (tripDays.isEmpty()) open = true else choosing = true },
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(6.dp),
        // By night Material's hairline cannot be seen on the page.
        border = if (Theme.colors.dark) {
            BorderStroke(1.dp, Theme.colors.controlBorder)
        } else {
            ButtonDefaults.outlinedButtonBorder(enabled = true)
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(label, style = Type.small, color = Theme.colors.muted)
                Text(
                    if (tripDays.isEmpty()) Dates.full(day) else "${Dates.weekday(day)}, ${Dates.full(day)}",
                    style = Type.bold, color = Theme.colors.ink,
                )
            }
            if (tripDays.isNotEmpty()) {
                Text(
                    stringResource(R.string.change_day), style = Type.bold, color = Theme.colors.tealAccent,
                    modifier = Modifier.atMostShare(0.4f), textAlign = TextAlign.End,
                )
            }
        }
    }
    if (choosing) {
        DayChooser(
            tripDays, day,
            onDay = { choosing = false; onChange(it) },
            onOther = { choosing = false; open = true },
            onDismiss = { choosing = false },
        )
    }
    if (open) CalendarDialog(day, onDay = { open = false; onChange(it) }, onDismiss = { open = false })
}

/** Any date of the calendar, opened on [day]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarDialog(day: String, onDay: (String) -> Unit, onDismiss: () -> Unit) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = runCatching {
            LocalDate.parse(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }.getOrNull(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                val picked = state.selectedDateMillis
                if (picked == null) onDismiss() else onDay(Instant.ofEpochMilli(picked).atZone(ZoneOffset.UTC).toLocalDate().toString())
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) {
        DatePicker(state)
    }
}

/** The days of the trip, one of which is nearly always the right one. */
@Composable
private fun DayChooser(
    days: List<String>,
    selected: String,
    onDay: (String) -> Unit,
    onOther: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.change_day)) },
        text = {
            LazyColumn(
                // Opens near the day it has, also on a long trip.
                state = rememberLazyListState((days.indexOf(selected) - 2).coerceAtLeast(0)),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(days) { index, day -> DayRow(index + 1, day, day == selected) { onDay(day) } }
            }
        },
        confirmButton = { TextButton(onClick = onOther) { Text(stringResource(R.string.other_date)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** One day of the trip to choose. */
@Composable
fun DayRow(number: Int, day: String, active: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
            .background(if (active) Theme.colors.sky else Color.Transparent)
            .selectable(selected = active, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.day_number, number), style = Type.heading(15), color = Theme.colors.berryAccent)
        Text(
            "${Dates.weekday(day)}, ${Dates.full(day)}",
            style = Type.bold, color = Theme.colors.ink, modifier = Modifier.weight(1f),
        )
    }
}

/** The dashed ring of the place "stamp". */
fun Modifier.dashedCircle(color: Color): Modifier = drawBehind {
    drawCircle(
        color = color,
        radius = size.minDimension / 2 - 1.dp.toPx(),
        style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
    )
}

/**
 * For the figure at the end of a row: it takes the room it needs, but never more than [share] of
 * the row, so that a long name or a huge amount wraps instead of squeezing the text beside it
 * into a column of single letters.
 */
fun Modifier.atMostShare(share: Float): Modifier = layout { measurable, constraints ->
    val limit = if (constraints.hasBoundedWidth) (constraints.maxWidth * share).toInt() else constraints.maxWidth
    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = limit.coerceAtLeast(0)))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** A person as a dot of their colour with their initial. Decorative: say the name next to it. */
@Composable
fun MemberDot(member: Member?, size: Dp = 22.dp) {
    Box(
        Modifier.size(size).background(member?.let { Palette.parse(it.color) } ?: Theme.colors.run { if (dark) teal else muted }, CircleShape)
            .border(1.dp, Theme.colors.memberRing, CircleShape).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        val initial = member?.name?.trim().orEmpty()
        // Sized with the dot, not with the system's letter size, so that it stays inside.
        val letter = with(LocalDensity.current) { (size * 0.55f).toSp() }
        Text(
            if (initial.isEmpty()) "?" else initial.substring(0, initial.offsetByCodePoints(0, 1)).uppercase(),
            style = Type.small.copy(fontSize = letter, lineHeight = letter), color = Theme.colors.onFill,
        )
    }
}

/** The dotted rule between the lines of a paper ticket. */
fun Modifier.dottedLineBelow(color: Color): Modifier = drawBehind {
    drawLine(
        color,
        Offset(0f, size.height),
        Offset(size.width, size.height),
        strokeWidth = 1.5.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())),
    )
}

/** A sheet of paper with a title, like the bill. */
@Composable
fun PaperCard(title: Int, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().shadow(6.dp, RectangleShape).background(Theme.colors.card)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(
            stringResource(title), style = Type.heading(19),
            modifier = Modifier.padding(bottom = 4.dp).semantics { heading() },
        )
        content()
    }
}
