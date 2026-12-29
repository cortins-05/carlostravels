package com.cortins.carlostravels.ui.trips

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.Money
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.ui.components.Chips
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.ColorPicker
import com.cortins.carlostravels.ui.components.DateField
import com.cortins.carlostravels.ui.components.EditorScreen
import com.cortins.carlostravels.ui.components.Field
import com.cortins.carlostravels.ui.components.IconAction
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.components.discardGuard
import com.cortins.carlostravels.ui.theme.Palette
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

data class MemberDraft(val id: String?, val name: String, val color: String, val isMe: Boolean, val inUse: Boolean = false)

data class TripDraft(
    val name: String,
    val startDate: String,
    val endDate: String,
    val baseCurrency: String,
    val members: List<MemberDraft>,
)

private val memberSaver = listSaver<SnapshotStateList<MemberDraft>, Any>(
    save = { list -> list.flatMap { listOf(it.id.orEmpty(), it.name, it.color, it.isMe, it.inUse) } },
    restore = { saved ->
        mutableStateListOf<MemberDraft>().apply {
            addAll(
                saved.chunked(5).map {
                    MemberDraft((it[0] as String).ifEmpty { null }, it[1] as String, it[2] as String, it[3] as Boolean, it[4] as Boolean)
                },
            )
        }
    },
)

@Composable
fun TripFormScreen(
    initial: TripDraft,
    editing: Boolean,
    currencyLocked: Boolean,
    onSave: (TripDraft) -> Unit,
    onDelete: (() -> Unit)?,
    onClose: () -> Unit,
    /** To choose from for a new trip; asked only when there is more than one. */
    groups: List<Group> = emptyList(),
    groupId: String? = null,
    onGroup: (String) -> Unit = {},
) {
    var name by rememberSaveable { mutableStateOf(initial.name) }
    var start by rememberSaveable { mutableStateOf(initial.startDate) }
    var end by rememberSaveable { mutableStateOf(initial.endDate) }
    var currency by rememberSaveable { mutableStateOf(initial.baseCurrency) }
    val members = rememberSaveable(saver = memberSaver) {
        mutableStateListOf<MemberDraft>().apply { addAll(initial.members) }
    }
    fun freeColor() = Palette.members.firstOrNull { c -> members.none { it.color == c } } ?: Palette.members.first()
    var newName by rememberSaveable { mutableStateOf("") }
    var newColor by rememberSaveable { mutableStateOf(freeColor()) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    val dirty = name != initial.name || start != initial.startDate || end != initial.endDate ||
        currency != initial.baseCurrency || members.toList() != initial.members || newName.isNotBlank()
    val close = discardGuard(dirty, onClose)
    BackHandler(onBack = close)

    val dateError = when {
        end < start -> stringResource(R.string.end_before_start)
        TripState.dateRange(start, end).size >= 366 -> stringResource(R.string.trip_too_long)
        else -> null
    }
    val currencyOk = Money.isCurrency(currency)

    fun addMember() {
        if (newName.isBlank()) return
        members += MemberDraft(null, newName.trim(), newColor, isMe = false)
        newName = ""
        newColor = freeColor()
    }

    EditorScreen(
        title = stringResource(if (editing) R.string.edit_trip else R.string.new_trip),
        onClose = close,
        onDelete = onDelete,
        deleteText = stringResource(R.string.delete_trip_confirm_text),
    ) {
        Field(
            name, { name = it.take(60) }, stringResource(R.string.trip_name),
            error = if (submitted && name.isBlank()) stringResource(R.string.required_field) else null,
        )
        if (groups.size > 1) {
            Chips(
                stringResource(R.string.group_of_trip), groups,
                selected = { it.id == groupId }, text = { it.name }, onClick = { onGroup(it.id) },
            )
        }
        DateField(stringResource(R.string.start_date), start, {
            start = it
            if (end < it) end = it
        })
        DateField(stringResource(R.string.end_date), end, { end = it })
        if (dateError != null) Text(dateError, style = Type.small, color = Theme.colors.berryAccent)
        if (currencyLocked) {
            Text("${stringResource(R.string.base_currency)}: $currency", style = Type.bold)
            Text(stringResource(R.string.base_currency_locked), style = Type.small, color = Theme.colors.muted)
        } else {
            Field(
                currency, { currency = it.filter(Char::isLetter).take(3).uppercase() },
                stringResource(R.string.base_currency),
                error = if (!currencyOk) stringResource(R.string.invalid_currency) else null,
                capitalization = KeyboardCapitalization.Characters,
            )
        }

        Text(stringResource(R.string.travellers), style = Type.heading(20))
        members.forEachIndexed { index, member ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(20.dp).background(Palette.parse(member.color), CircleShape).then(
                        if (Theme.colors.dark) Modifier.border(1.dp, Theme.colors.memberRing, CircleShape) else Modifier,
                    ),
                )
                Text(
                    "  ${member.name} " + if (member.isMe) stringResource(R.string.you) else "",
                    style = Type.bold,
                    modifier = Modifier.weight(1f),
                )
                if (!member.isMe && !member.inUse) {
                    IconAction(AppIcons.Close, stringResource(R.string.remove_person, member.name), { members.removeAt(index) })
                }
            }
            if (member.inUse && !member.isMe) {
                Text(stringResource(R.string.person_in_use), style = Type.small, color = Theme.colors.muted)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(newName, { newName = it.take(30) }, stringResource(R.string.traveller_name), capitalization = KeyboardCapitalization.Words)
            ColorPicker(newColor) { newColor = it }
            SecondaryButton(stringResource(R.string.add_traveller), ::addMember, icon = AppIcons.Plus)
        }
        PrimaryButton(
            stringResource(R.string.save),
            onClick = {
                submitted = true
                if (name.isNotBlank() && dateError == null && currencyOk) {
                    // A name typed but not yet added is still meant to travel.
                    addMember()
                    onSave(TripDraft(name.trim(), start, end, currency, members.toList()))
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
