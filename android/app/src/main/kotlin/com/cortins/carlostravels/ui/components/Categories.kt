package com.cortins.carlostravels.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.ui.theme.Palette
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

/**
 * The round paper label of a category. It always goes next to the name: colour and drawing are
 * never the only clue.
 */
@Composable
fun CategoryTag(category: Category, size: Dp = 24.dp) {
    val dark = Theme.colors.dark
    Box(
        Modifier.size(size).background(Palette.parse(category.color), CircleShape)
            .then(if (dark) Modifier.border(1.dp, Theme.colors.memberRing, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(AppIcons.category(category.icon), null, Modifier.size(size * 0.66f), tint = Color.White)
    }
}

/** Name, drawing and colour of a category. [taken] says whether another one already has the name. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoryDialog(
    title: String,
    initial: Category,
    taken: (String) -> Boolean,
    onSave: (Category) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    var name by rememberSaveable { mutableStateOf(initial.name) }
    var icon by rememberSaveable { mutableStateOf(initial.icon) }
    var color by rememberSaveable { mutableStateOf(initial.color) }
    val clean = Category.clean(name)
    val repeated = clean != null && taken(clean)
    val iconNames = stringArrayResource(R.array.category_icons)
    // A page over the one being written, so that the keyboard and both grids have room.
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        EditorScreen(title, onDismiss) {
            Field(
                name,
                // Never longer than a name may be, without cutting a character in half.
                { if (it.codePointCount(0, it.length) <= Category.MAX_NAME_POINTS) name = it },
                stringResource(R.string.category_name),
                capitalization = KeyboardCapitalization.Sentences,
                error = if (repeated) stringResource(R.string.category_duplicate) else null,
            )
            Text(stringResource(R.string.category_icon), style = Type.small, color = Theme.colors.muted)
            FlowRow {
                Category.icons.forEachIndexed { index, code ->
                    val chosen = code == icon
                    Box(
                        Modifier.size(48.dp)
                            .selectable(selected = chosen, role = Role.RadioButton) { icon = code }
                            .semantics { contentDescription = iconNames[index] },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.size(40.dp)
                                .then(if (chosen) Modifier.background(Theme.colors.sun, CircleShape) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                AppIcons.category(code), null, Modifier.size(24.dp),
                                tint = if (chosen) Theme.colors.onSun else Theme.colors.ink,
                            )
                        }
                    }
                }
            }
            Text(stringResource(R.string.category_color), style = Type.small, color = Theme.colors.muted)
            ColorPicker(color) { color = it }
            PrimaryButton(
                stringResource(R.string.save),
                { clean?.let { onSave(Category(it, icon, color)) } },
                Modifier.fillMaxWidth(),
                enabled = clean != null && !repeated,
            )
            if (onDelete != null) {
                SecondaryButton(stringResource(R.string.category_delete), onDelete, Modifier.fillMaxWidth())
            }
        }
    }
}

/** A new category as it is first offered: a colour no other one has, if any is left. */
fun newCategory(name: String, set: CategorySet, others: Collection<Category> = emptyList()): Category {
    val used = (set.active.map { set[it] } + others).map { it.color }.toSet()
    val color = Palette.members.firstOrNull { it !in used } ?: Palette.members[(set.active.size + others.size) % Palette.members.size]
    return Category(name, "label", color)
}
