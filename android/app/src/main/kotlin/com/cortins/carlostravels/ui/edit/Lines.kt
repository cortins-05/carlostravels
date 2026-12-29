package com.cortins.carlostravels.ui.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.Breakdown
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Money
import com.cortins.carlostravels.domain.ReceiptItem
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.ui.components.CategoryTag
import com.cortins.carlostravels.ui.components.Field
import com.cortins.carlostravels.ui.components.MemberDot
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.components.atMostShare
import com.cortins.carlostravels.ui.components.chipBorder
import com.cortins.carlostravels.ui.components.chipColors
import com.cortins.carlostravels.ui.components.dottedLineBelow
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.rememberProgress
import com.cortins.carlostravels.ui.motion.touchCompletes
import com.cortins.carlostravels.ui.theme.OnSun
import com.cortins.carlostravels.ui.theme.Tabular
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Lines read from a ticket, in the currency they were read in. */
data class IncomingLines(val currency: String, val items: List<ReceiptItem>)

/** A line as it is being written: the amount is the text in its field, without the sign. */
@Serializable
data class LineDraft(
    val id: String,
    val name: String = "",
    val quantity: String = "",
    val amount: String = "",
    val discount: Boolean = false,
    val category: String? = null,
    /** Null while everyone in the expense shares it. */
    val people: List<String>? = null,
) {
    val isEmpty: Boolean get() = name.isBlank() && amount.isBlank()

    fun amountMinor(currency: String): Long? =
        Money.parse(amount, currency)?.let { if (discount) -it else it }

    /** The same figures with the decimals of another currency. */
    fun inCurrency(from: String, to: String): LineDraft {
        if (Money.decimals(from) == Money.decimals(to)) return this
        val minor = Money.parse(amount, from) ?: return this
        val figure = BigDecimal.valueOf(minor, Money.decimals(from)).setScale(Money.decimals(to), RoundingMode.HALF_UP)
        return copy(amount = figure.toPlainString().replace('.', ','))
    }

    /** Who shares it among [participants], by the same rule as the accounts. */
    fun sharedBy(participants: Set<String>): Set<String> =
        people.orEmpty().filterTo(mutableSetOf()) { it in participants }.ifEmpty { participants }

    fun toItem(currency: String, participants: Set<String>): ReceiptItem? {
        val minor = amountMinor(currency) ?: return null
        val who = sharedBy(participants)
        return ReceiptItem(
            id, name.trim(), quantity.trim().replace(',', '.').ifEmpty { null }, minor, category,
            who.takeIf { it != participants }?.sorted(),
        )
    }

    companion object {
        fun of(item: ReceiptItem, currency: String) = LineDraft(
            item.id, item.name, item.quantity.orEmpty(),
            Money.toInput(kotlin.math.abs(item.amountMinor), currency),
            item.amountMinor < 0, item.category, item.participantIds,
        )
    }
}

/** Keeps the lines through rotation and the death of the process. */
val LinesSaver = Saver<List<LineDraft>, String>(
    save = { Json.encodeToString(ListSerializer(LineDraft.serializer()), it) },
    restore = { Json.decodeFromString(ListSerializer(LineDraft.serializer()), it) },
)

/** "Ver desglose" and, when open, the ticket stuck under the total. */
@Composable
fun LinesSection(
    state: TripState,
    lines: List<LineDraft>,
    onChange: (List<LineDraft>) -> Unit,
    shown: Boolean,
    onShow: (Boolean) -> Unit,
    currency: String,
    totalMinor: Long?,
    participants: Set<String>,
    looking: Boolean,
    categories: CategorySet = state.categories,
    drafts: Set<String> = emptySet(),
    onNewCategory: (String) -> Unit = {},
    onChangeDraft: (String) -> Unit = {},
) {
    // Zero is how a reader leaves a figure it could not check against the ticket.
    fun doubtful(line: LineDraft) = (line.amountMinor(currency) ?: 0L) == 0L
    val toReview = lines.count { !it.isEmpty && doubtful(it) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryButton(
            stringResource(
                when {
                    shown -> R.string.lines_hide
                    lines.isEmpty() -> R.string.lines_add_all
                    else -> R.string.lines_show
                },
            ) +
                if (!shown && lines.isNotEmpty()) {
                    " · " + pluralStringResource(R.plurals.lines_count, lines.size, lines.size)
                } else {
                    ""
                },
            { onShow(!shown) },
            Modifier.fillMaxWidth(),
        )
        if (looking && lines.isEmpty()) {
            Text(stringResource(R.string.lines_looking), style = Type.hand(20), color = Theme.colors.muted)
        }
        if (!shown && toReview > 0) {
            Text(
                pluralStringResource(R.plurals.lines_doubtful, toReview, toReview),
                style = Type.small, color = Theme.colors.onSun,
                modifier = Modifier.background(Theme.colors.sun).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        if (shown) {
            Paper(
                state, lines, onChange, currency, totalMinor, participants, ::doubtful,
                categories, drafts, onNewCategory, onChangeDraft,
            )
        }
    }
}

@Composable
private fun Paper(
    state: TripState,
    lines: List<LineDraft>,
    onChange: (List<LineDraft>) -> Unit,
    currency: String,
    totalMinor: Long?,
    participants: Set<String>,
    doubtful: (LineDraft) -> Boolean,
    categories: CategorySet,
    drafts: Set<String>,
    onNewCategory: (String) -> Unit,
    onChangeDraft: (String) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    // The lines settle one after another the first time the ticket is shown, not after rotating.
    var settled by rememberSaveable { mutableStateOf(false) }
    val play = remember { !settled }
    val total = Motion.TICKET
    val progress = rememberProgress(play, total, linear = true)
    LaunchedEffect(Unit) { settled = true }
    val each = total - Motion.LINE_STAGGERED * Motion.LINE_STEP
    fun Modifier.settling(index: Int) = graphicsLayer {
        val start = minOf(index, Motion.LINE_STAGGERED) * Motion.LINE_STEP
        val t = ((progress.value * total - start) / each).coerceIn(0f, 1f)
        alpha = t
        translationY = (1f - Motion.smooth.transform(t)) * -10.dp.toPx()
    }

    Column(Modifier.fillMaxWidth().touchCompletes(progress)) {
        Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(
                Modifier.fillMaxWidth().shadow(6.dp, RectangleShape).background(Theme.colors.card)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
            ) {
                Text(stringResource(R.string.lines_title), style = Type.heading(19), modifier = Modifier.semantics { heading() })
                Text(
                    stringResource(if (lines.isEmpty()) R.string.lines_empty else R.string.lines_help),
                    style = Type.small, color = Theme.colors.muted,
                )
                lines.forEachIndexed { index, line ->
                    key(line.id) {
                        Line(
                            state, line, currency, participants, doubtful(line), open == line.id,
                            onToggle = { open = if (open == line.id) null else line.id },
                            onChange = { changed -> onChange(lines.map { if (it.id == line.id) changed else it }) },
                            onDelete = { open = null; onChange(lines.filterNot { it.id == line.id }) },
                            categories = categories,
                            drafts = drafts,
                            onNewCategory = { onNewCategory(line.id) },
                            onChangeDraft = onChangeDraft,
                            modifier = Modifier.settling(index),
                        )
                    }
                }
                // More lines than this and no phone would read the breakdown.
                if (lines.size < Breakdown.MAX_ITEMS) {
                    SecondaryButton(
                        stringResource(R.string.line_add),
                        {
                            val id = newId()
                            onChange(lines + LineDraft(id))
                            open = id
                        },
                        Modifier.padding(top = 8.dp),
                    )
                }
                if (lines.any { !it.isEmpty }) Sums(lines, currency, totalMinor, participants)
            }
            // The same tape that holds the photos of the diary.
            Box(
                Modifier.align(Alignment.TopCenter).offset(y = (-9).dp).rotate(-3f).size(72.dp, 19.dp)
                    .background(Theme.colors.sun.copy(alpha = 0.9f)),
            )
        }
        if (totalMinor != null && participants.isNotEmpty() && lines.any { !it.isEmpty }) {
            Shares(state, lines, currency, totalMinor, participants)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Line(
    state: TripState,
    line: LineDraft,
    currency: String,
    participants: Set<String>,
    doubtful: Boolean,
    open: Boolean,
    onToggle: () -> Unit,
    onChange: (LineDraft) -> Unit,
    onDelete: () -> Unit,
    categories: CategorySet,
    drafts: Set<String>,
    onNewCategory: () -> Unit,
    onChangeDraft: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val who = line.sharedBy(participants)
    val people = state.members.filter { it.id in who }
    val amount = line.amountMinor(currency)
    Column(modifier.fillMaxWidth().dottedLineBelow(Theme.colors.dotted)) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(if (open) R.string.line_close_action else R.string.line_edit_action),
                    onClick = onToggle,
                )
                .padding(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val quantity = line.quantity.takeIf { it.isNotBlank() && it != "1" }?.let { "${it.replace('.', ',')} × " }
                Text(
                    quantity.orEmpty() + line.name.ifBlank { stringResource(R.string.line_unnamed) },
                    style = Type.body, modifier = Modifier.weight(1f),
                )
                Text(
                    amount?.let { Money.formatNumber(it, currency) } ?: "—",
                    style = Type.bold.merge(Tabular), textAlign = TextAlign.End,
                    modifier = Modifier.atMostShare(0.5f),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                val description = if (who == participants) {
                    stringResource(R.string.line_shared_by_all)
                } else {
                    stringResource(R.string.line_shared_by, people.joinToString { it.value.name })
                }
                Row(
                    Modifier.semantics { contentDescription = description },
                    horizontalArrangement = Arrangement.spacedBy((-4).dp),
                ) {
                    people.forEach { MemberDot(it.value) }
                }
                line.category?.let {
                    val category = categories[it]
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        CategoryTag(category, 18.dp)
                        Text(category.name, style = Type.small, color = Theme.colors.muted)
                    }
                }
                if (doubtful) {
                    Text(
                        stringResource(R.string.line_review), style = Type.small,
                        color = Theme.colors.onSun,
                        modifier = Modifier.background(Theme.colors.sun).padding(horizontal = 6.dp),
                    )
                }
            }
        }
        if (open) {
            Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.line_who), style = Type.small, color = Theme.colors.muted)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.members.filter { it.id in participants }.forEach { member ->
                            FilterChip(
                                selected = member.id in who,
                                onClick = {
                                    // The last person cannot be taken off: a line belongs to someone.
                                    val next = if (member.id in who) who - member.id else who + member.id
                                    if (next.isNotEmpty()) {
                                        onChange(line.copy(people = next.takeIf { it != participants }?.sorted()))
                                    }
                                },
                                label = { Text(member.value.name, style = Type.small) },
                                leadingIcon = { MemberDot(member.value) },
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = chipColors(),
                                border = chipBorder(member.id in who),
                            )
                        }
                    }
                }
                Field(line.name, { onChange(line.copy(name = it.take(80))) }, stringResource(R.string.line_name))
                Field(
                    line.amount, { onChange(line.copy(amount = it.take(18))) }, stringResource(R.string.line_amount),
                    keyboard = KeyboardType.Decimal,
                    error = if (line.amount.isNotBlank() && amount == null) stringResource(R.string.invalid_amount) else null,
                )
                // A chip instead of a minus sign, which many number keyboards do not offer.
                FilterChip(
                    selected = line.discount,
                    onClick = { onChange(line.copy(discount = !line.discount)) },
                    label = { Text(stringResource(R.string.line_discount), style = Type.small) },
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = chipColors(),
                    border = chipBorder(line.discount),
                )
                Field(
                    line.quantity, { onChange(line.copy(quantity = it.take(12))) },
                    stringResource(R.string.line_quantity), keyboard = KeyboardType.Decimal,
                )
                CategoryChips(
                    stringResource(R.string.line_category), categories, drafts, line.category,
                    onSelect = { onChange(line.copy(category = it)) },
                    onNew = onNewCategory,
                    onChangeDraft = onChangeDraft,
                    sameAsExpense = true,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryButton(stringResource(R.string.line_done), onToggle)
                    SecondaryButton(stringResource(R.string.line_delete), onDelete)
                }
            }
        }
    }
}

/** The foot of the slip. The app adds up, never the model. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Sums(
    lines: List<LineDraft>,
    currency: String,
    totalMinor: Long?,
    participants: Set<String>,
) {
    val items = lines.filterNot { it.isEmpty }.mapNotNull { it.toItem(currency, participants) }
    val sum = items.sumOf { it.amountMinor }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Amount(stringResource(R.string.lines_sum), Money.formatNumber(sum, currency), Type.body)
        if (totalMinor == null) return@Column
        val difference = totalMinor - sum
        if (difference != 0L) {
            // Written by hand in the margin, as on a real ticket.
            Amount(
                stringResource(R.string.lines_unitemized), Money.formatNumber(difference, currency), Type.hand(24),
            )
            Text(
                stringResource(if (difference < 0) R.string.lines_over else R.string.lines_unitemized_help),
                style = Type.small, color = Theme.colors.muted,
            )
        }
        Amount(stringResource(R.string.lines_total), Money.format(totalMinor, currency), Type.heading(20))
    }
}

/** What each person would have of this ticket, on a yellow note as "Para quedar en paz". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Shares(
    state: TripState,
    lines: List<LineDraft>,
    currency: String,
    totalMinor: Long,
    participants: Set<String>,
) {
    val items = lines.filterNot { it.isEmpty }.mapNotNull { it.toItem(currency, participants) }
    val expense = Expense(
        "", "", "", totalMinor, currency, "1", Category.OTHER, "", participants.sorted(), items = items,
    )
    if (!Breakdown.applies(expense)) return
    val shares = Breakdown.shares(expense, totalMinor)
    OnSun {
        Column(
            Modifier.fillMaxWidth().padding(top = 12.dp).rotate(-0.4f).background(Theme.colors.sun).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.lines_shares), style = Type.heading(19), modifier = Modifier.semantics { heading() })
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.members.filter { it.id in participants }.forEach { member ->
                    Row(
                        Modifier.semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MemberDot(member.value)
                        Column {
                            Text(member.value.name, style = Type.small)
                            Text(Money.formatNumber(shares[member.id] ?: 0L, currency), style = Type.bold.merge(Tabular))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Amount(label: String, amount: String, style: androidx.compose.ui.text.TextStyle) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = style, modifier = Modifier.weight(1f))
        Text(amount, style = style.merge(Tabular), textAlign = TextAlign.End, modifier = Modifier.atMostShare(0.6f))
    }
}
