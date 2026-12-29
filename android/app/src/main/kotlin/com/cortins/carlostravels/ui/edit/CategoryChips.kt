package com.cortins.carlostravels.ui.edit

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.CategoryChoice
import com.cortins.carlostravels.domain.CategoryHint
import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.ReceiptItem
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.CategoryTag
import com.cortins.carlostravels.ui.components.Chips
import com.cortins.carlostravels.ui.components.newCategory
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

private const val NEW = "+"

/**
 * The categories to choose from, ending with "Nueva". [drafts] are the ones not stored yet: they
 * are created only if the expense is saved with them, and tapping the chosen one changes it.
 * With [sameAsExpense] there is also the option of none, for a line.
 */
@Composable
internal fun CategoryChips(
    label: String,
    set: CategorySet,
    drafts: Set<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
    onNew: () -> Unit,
    onChangeDraft: (String) -> Unit,
    sameAsExpense: Boolean = false,
) {
    val chosen = selected?.let(set::resolve)
    val options: List<String?> =
        (if (sameAsExpense) listOf(null) else emptyList()) + set.active + if (set.canCreate) listOf(NEW) else emptyList()
    Chips(
        label, options,
        selected = { it == chosen },
        text = {
            when (it) {
                null -> stringResource(R.string.line_category_same)
                NEW -> stringResource(R.string.category_new)
                in drafts -> stringResource(R.string.category_new_named, set[it].name)
                else -> set[it].name
            }
        },
        onClick = {
            when {
                it == NEW -> onNew()
                it != null && it in drafts && it == chosen -> onChangeDraft(it)
                else -> onSelect(it)
            }
        },
        leading = {
            when (it) {
                null -> Unit
                NEW -> Icon(AppIcons.Plus, null, Modifier.size(18.dp))
                else -> CategoryTag(set[it], 22.dp)
            }
        },
    )
}

internal class Proposed(val category: String?, val items: List<ReceiptItem>, val drafts: Map<String, Category>)

/** What a reading says about categories, with drafts for the new names it proposes. */
internal fun propose(
    set: CategorySet,
    main: CategoryHint,
    items: List<ReceiptItem>,
    drafts: Map<String, Category> = emptyMap(),
): Proposed {
    val choices = set.suggest(main, items.map { CategoryHint(it.category, it.suggestedCategory) })
    val all = LinkedHashMap(drafts)
    fun id(choice: CategoryChoice?): String? = when (choice) {
        null -> null
        is CategoryChoice.Existing -> choice.id
        is CategoryChoice.New ->
            all.entries.firstOrNull { Category.key(it.value.name) == Category.key(choice.name) }?.key
                ?: newId().also { all[it] = newCategory(choice.name, set, all.values) }
    }
    val category = id(choices.first())
    val lines = items.mapIndexed { index, item -> item.copy(category = id(choices[index + 1]), suggestedCategory = null) }
    return Proposed(category, lines, all)
}

private val drafts = MapSerializer(String.serializer(), Category.serializer())

/** Keeps the new categories of a form through rotation and the death of the process. */
internal val DraftsSaver = Saver<Map<String, Category>, String>(
    save = { Json.encodeToString(drafts, it) },
    restore = { Json.decodeFromString(drafts, it) },
)
