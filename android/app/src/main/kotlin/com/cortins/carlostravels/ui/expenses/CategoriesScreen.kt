package com.cortins.carlostravels.ui.expenses

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.CategoryDialog
import com.cortins.carlostravels.ui.components.CategoryTag
import com.cortins.carlostravels.ui.components.Chips
import com.cortins.carlostravels.ui.components.EditorScreen
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.newCategory
import com.cortins.carlostravels.ui.theme.OnSun
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

/** How many expenses and lines each active category has. */
private fun uses(state: TripState): Map<String, Int> =
    state.expenses.flatMap { expense ->
        listOf(expense.value.category) + expense.value.items.orEmpty().mapNotNull { it.category }
    }.groupingBy(state.categories::resolve).eachCount()

/** The categories of the trip: the labels of the notebook, to make, change and put away. */
@Composable
fun CategoriesScreen(
    state: TripState,
    onSave: (String, Category) -> Unit,
    onClose: () -> Unit,
) {
    val set: CategorySet = state.categories
    val counts = uses(state)
    // "" while a new one is being made.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var destination by rememberSaveable { mutableStateOf(Category.OTHER) }
    var deleted by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(onBack = onClose)

    EditorScreen(stringResource(R.string.categories), onClose, onDelete = null) {
        deleted?.let { id ->
            val before = set.entity(id) ?: return@let
            OnSun {
                Row(
                    Modifier.fillMaxWidth().background(Theme.colors.sun).padding(start = 14.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.category_deleted, before.name), style = Type.bold, modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = {
                            onSave(id, before.copy(replacedBy = null))
                            deleted = null
                        },
                    ) { Text(stringResource(R.string.undo), style = Type.bold, color = Theme.colors.onSun) }
                }
            }
        }
        set.active.forEach { id ->
            val category = set[id]
            val count = counts[id] ?: 0
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(10.dp)).background(Theme.colors.card)
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.category_edit)) { editing = id }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CategoryTag(category, 36.dp)
                Column(Modifier.weight(1f)) {
                    Text(category.name, style = Type.bold)
                    Text(
                        if (count == 0) {
                            stringResource(R.string.category_unused)
                        } else {
                            pluralStringResource(R.plurals.category_uses, count, count)
                        },
                        style = Type.small, color = Theme.colors.muted,
                    )
                }
            }
        }
        if (set.canCreate) {
            PrimaryButton(
                stringResource(R.string.category_new), { editing = "" },
                Modifier.fillMaxWidth(), icon = AppIcons.Plus,
            )
        } else {
            Text(stringResource(R.string.category_limit), style = Type.small, color = Theme.colors.muted)
        }
    }

    editing?.let { id ->
        CategoryDialog(
            stringResource(if (id.isEmpty()) R.string.category_new_title else R.string.category_edit),
            initial = if (id.isEmpty()) newCategory("", set) else set[id],
            taken = { set.match(it, excluding = id) != null },
            onSave = {
                onSave(id.ifEmpty { newId() }, it)
                editing = null
            },
            onDismiss = { editing = null },
            onDelete = if (id.isEmpty() || id == Category.OTHER) {
                null
            } else {
                {
                    editing = null
                    destination = Category.OTHER
                    deleting = id
                }
            },
        )
    }

    deleting?.let { id ->
        // It may have gone already, from another phone.
        if (id !in set.active) return@let
        val count = counts[id] ?: 0
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.category_delete_title, set[id].name)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (count == 0) {
                        Text(stringResource(R.string.category_delete_empty))
                    } else {
                        Text(pluralStringResource(R.plurals.category_delete_uses, count, count))
                        Chips(
                            stringResource(R.string.category_move_to), set.active - id,
                            selected = { it == destination },
                            text = { set[it].name },
                            onClick = { destination = it },
                            leading = { CategoryTag(set[it], 22.dp) },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSave(id, set[id].copy(replacedBy = destination.takeIf { it in set.active && it != id } ?: Category.OTHER))
                        deleted = id
                        deleting = null
                    },
                ) { Text(stringResource(R.string.category_delete_confirm)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
