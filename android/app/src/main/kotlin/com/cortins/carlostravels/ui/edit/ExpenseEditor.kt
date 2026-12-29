package com.cortins.carlostravels.ui.edit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.KnownRate
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.CategoryHint
import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Money
import com.cortins.carlostravels.domain.ReceiptProposal
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.receipts.ReadingNote
import com.cortins.carlostravels.ui.components.CategoryDialog
import com.cortins.carlostravels.ui.components.Chips
import com.cortins.carlostravels.ui.components.ConfirmDialog
import com.cortins.carlostravels.ui.components.DateField
import com.cortins.carlostravels.ui.components.EditorScreen
import com.cortins.carlostravels.ui.components.Field
import com.cortins.carlostravels.ui.components.MediaImage
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.ReadingLine
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.components.discardGuard
import com.cortins.carlostravels.ui.components.newCategory
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.rememberProgress
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Where the values of the form came from, to tell the person how much to trust them. */
enum class Prefill { NONE, AI_PROPOSAL, OCR_HINT }

/** Fields filled one by one after reading a ticket. */
private const val FIELDS = 3

private val commonCurrencies = listOf("EUR", "USD", "GBP", "CHF", "JPY", "CNY", "MAD")

/** "28 dic", as the rate line says it. */
private fun shortDate(day: String): String = runCatching {
    LocalDate.parse(day).format(DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("es-ES"))).trimEnd('.')
}.getOrDefault(day)

/** The starting values of a form filled from a reading; doubtful fields stay empty. */
fun expenseFrom(blank: Expense, proposal: ReceiptProposal, baseCurrency: String): Expense = blank.copy(
    title = proposal.merchant.orEmpty(),
    amountMinor = proposal.amountMinor ?: 0,
    // Not read is not the trip's currency: it is left to be chosen.
    currency = proposal.currency.orEmpty(),
    rateToBase = if (proposal.currency == baseCurrency) "1" else "",
    category = proposal.category ?: blank.category,
    day = proposal.date ?: blank.day,
    items = proposal.items.ifEmpty { null },
)

/**
 * Manual entry, editing and receipt confirmation: nothing is saved until the person presses the
 * button. An [initial] amount of 0 shows an empty field.
 */
@Composable
fun ExpenseEditor(
    state: TripState,
    initial: Expense,
    title: String,
    prefill: Prefill,
    /** OCR results that arrive after the form opens: applied once, to fields nobody has touched. */
    hint: ReceiptProposal?,
    lookingForHint: Boolean,
    /** True when some other expense already confirms this ticket. */
    alreadyConfirmed: Boolean,
    onSave: (Expense) -> Unit,
    onDelete: (() -> Unit)?,
    onDiscardReceipt: (() -> Unit)?,
    onClose: () -> Unit,
    /** Lines read from the ticket: applied once, and never over what the person did. */
    incomingLines: IncomingLines? = null,
    lookingForLines: Boolean = false,
    /** The new category name the reading proposes, when none of the trip's fits. */
    suggestedCategory: String? = null,
    /** The new categories the expense uses: called just before [onSave], to be stored with it. */
    onCreate: (Map<String, Category>) -> Unit = {},
    /** What was read on the ticket, to mark what is missing; null when there is no ticket or not yet. */
    reading: ReceiptProposal? = null,
    /** Who read the ticket. */
    note: ReadingNote? = null,
    rates: suspend (day: String, from: String, to: String) -> KnownRate? = { _, _, _ -> null },
) {
    val base = state.trip.value.baseCurrency
    // A figure without a currency was counted in the trip's.
    val counted = initial.currency.ifEmpty { base }
    var concept by rememberSaveable { mutableStateOf(initial.title) }
    var amount by rememberSaveable {
        mutableStateOf(if (initial.amountMinor == 0L) "" else Money.toInput(initial.amountMinor, counted))
    }
    var currency by rememberSaveable { mutableStateOf(initial.currency) }
    var rate by rememberSaveable { mutableStateOf(initial.rateToBase.replace('.', ',')) }
    // Worked out once; rotating finds it as it was left.
    val read = remember {
        if (prefill != Prefill.AI_PROPOSAL) {
            null
        } else {
            propose(state.categories, CategoryHint(initial.category, suggestedCategory), initial.items.orEmpty())
        }
    }
    var drafts by rememberSaveable(stateSaver = DraftsSaver) { mutableStateOf(read?.drafts.orEmpty()) }
    var category by rememberSaveable { mutableStateOf(read?.category ?: initial.category) }
    // What a category is being made for: "" the expense, a line by its id, or a draft to change.
    var making by rememberSaveable { mutableStateOf<String?>(null) }
    var day by rememberSaveable { mutableStateOf(initial.day) }
    var payer by rememberSaveable { mutableStateOf(initial.payerId) }
    var participants by rememberSaveable { mutableStateOf(initial.participantIds.joinToString(",")) }
    var warning by rememberSaveable { mutableStateOf(false) }
    var discarding by rememberSaveable { mutableStateOf(false) }
    // The fields the person has used, as ",name,name,". Survives rotation like the values.
    var touched by rememberSaveable { mutableStateOf(",") }
    var hintApplied by rememberSaveable { mutableStateOf(false) }
    fun touch(field: String) {
        if (",$field," !in touched) touched += "$field,"
    }
    fun untouched(field: String) = ",$field," !in touched
    // The day of the rate filled in by itself; null when there is none.
    var rateDate by rememberSaveable { mutableStateOf<String?>(null) }
    var enlarged by rememberSaveable { mutableStateOf(false) }
    var lines by rememberSaveable(stateSaver = LinesSaver) {
        mutableStateOf((read?.items ?: initial.items.orEmpty()).map { LineDraft.of(it, counted) })
    }
    var linesShown by rememberSaveable { mutableStateOf(false) }
    var linesApplied by rememberSaveable { mutableStateOf(lines.isNotEmpty()) }
    // The currency whose decimals the lines are written with: the last valid one.
    var linesCurrency by rememberSaveable { mutableStateOf(counted) }
    fun rewriteLines(code: String) {
        if (!Money.isCurrency(code)) return
        lines = lines.map { it.inCurrency(linesCurrency, code) }
        linesCurrency = code
    }
    val close = discardGuard(touched != ",", onClose)
    BackHandler(onBack = close)

    fun chooseCurrency(code: String) {
        touch("currency")
        // Choosing the currency already there must not erase the rate.
        if (code == currency) return
        currency = code
        rate = if (code == base) "1" else ""
        // A rate typed for the other currency is not one for this.
        rateDate = null
        touched = touched.replace(",rate,", ",")
        rewriteLines(code)
    }

    LaunchedEffect(currency, day) {
        if (currency == base || !Money.isCurrency(currency) || !untouched("rate")) return@LaunchedEffect
        // A stored rate never changes by itself.
        if (rate.isNotBlank() && rateDate == null) return@LaunchedEffect
        val found = rates(day, currency, base) ?: return@LaunchedEffect
        if (!untouched("rate")) return@LaunchedEffect
        rate = found.rate.replace('.', ',')
        rateDate = found.date
    }

    LaunchedEffect(hint) {
        if (hint == null || hintApplied) return@LaunchedEffect
        hintApplied = true
        if (untouched("concept") && concept.isBlank()) concept = hint.merchant.orEmpty()
        if (untouched("currency")) {
            hint.currency?.let {
                if (it != currency) {
                    currency = it
                    rate = if (it == base) "1" else ""
                    rewriteLines(it)
                }
            }
        }
        // An amount only makes sense in its own currency.
        if (untouched("amount") && amount.isBlank() && hint.amountMinor != null &&
            (hint.currency == null || hint.currency == currency)
        ) {
            amount = Money.toInput(hint.amountMinor, hint.currency ?: base)
        }
        if (untouched("day")) hint.date?.let { day = it }
        if (untouched("category")) hint.category?.let { category = it }
    }

    LaunchedEffect(incomingLines) {
        if (incomingLines == null || linesApplied) return@LaunchedEffect
        linesApplied = true
        if (untouched("lines") && lines.isEmpty()) {
            val proposed = propose(
                state.categories, CategoryHint(initial.category, suggestedCategory), incomingLines.items, drafts,
            )
            val used = proposed.items.map { it.category } + category
            drafts = proposed.drafts.filterKeys { it in drafts || it in used }
            lines = proposed.items.map {
                LineDraft.of(it, incomingLines.currency).inCurrency(incomingLines.currency, linesCurrency)
            }
        }
    }

    val selected = participants.split(',').filter { it.isNotEmpty() }.toSet()
    val amountMinor = Money.parse(amount, currency)?.takeIf { it > 0 }
    val parsedRate = if (currency == base) "1" else Money.parseRate(rate)
    val converted = if (amountMinor != null && parsedRate != null && Money.isCurrency(currency)) {
        runCatching { Money.toBase(amountMinor, currency, parsedRate, base) }.getOrNull()
    } else {
        null
    }
    // A line left completely empty is not a line; one with a name needs its amount.
    val written = lines.filterNot { it.isEmpty }
    val linesValid = written.all { it.amountMinor(currency) != null }
    val valid = concept.isNotBlank() && converted != null && selected.isNotEmpty() && payer.isNotEmpty() && linesValid

    val set = CategorySet(state.categories.stored + drafts)

    fun save() {
        val amountToSave = amountMinor ?: return
        val rateToSave = parsedRate ?: return
        val items = written.mapNotNull { it.toItem(currency, selected) }
        val used = setOf(category) + items.mapNotNull { it.category }
        // Someone may have made the same one while the form was open.
        val existing = drafts.mapNotNull { (id, draft) -> state.categories.match(draft.name)?.let { id to it } }.toMap()
        onCreate(drafts.filterKeys { it in used && it !in existing })
        onSave(
            initial.copy(
                payerId = payer,
                title = concept.trim(),
                amountMinor = amountToSave,
                currency = currency,
                rateToBase = rateToSave,
                category = existing[category] ?: category,
                day = day,
                participantIds = selected.sorted(),
                items = items.map { item -> item.copy(category = item.category?.let { existing[it] ?: it }) }.ifEmpty { null },
            ),
        )
    }

    // A proposal read by the model fills the form one field after another, once.
    var filled by rememberSaveable { mutableStateOf(false) }
    val play = remember { prefill == Prefill.AI_PROPOSAL && !filled }
    val filling = rememberProgress(play, FIELDS * Motion.FIELD_STEP, linear = true)
    LaunchedEffect(Unit) { filled = true }
    fun Modifier.field(order: Int) = graphicsLayer { alpha = (filling.value * FIELDS - order).coerceIn(0f, 1f) }

    EditorScreen(title, close, onDelete) {
        val notice = when {
            prefill == Prefill.AI_PROPOSAL -> R.string.proposal_notice
            prefill == Prefill.OCR_HINT && lookingForHint -> R.string.ocr_running
            prefill == Prefill.OCR_HINT && hint != null -> R.string.ocr_notice
            else -> null
        }
        if (notice != null) {
            Text(
                stringResource(notice), style = Type.bold, color = Theme.colors.onSun,
                modifier = Modifier.fillMaxWidth().background(Theme.colors.sun).padding(12.dp),
            )
        }
        note?.let { ReadingLine(it) }
        initial.receiptMediaId?.let {
            MediaImage(
                it, stringResource(R.string.receipt_image),
                Modifier.fillMaxWidth().height(260.dp)
                    .clickable(onClickLabel = stringResource(R.string.receipt_enlarge)) { enlarged = true },
                full = true, contentScale = ContentScale.Fit,
            )
        }
        Field(
            concept, { touch("concept"); concept = it.take(80) }, stringResource(R.string.expense_title_field),
            Modifier.field(0),
        )
        if (reading != null && reading.merchant == null && untouched("concept")) Review(R.string.review_unread)
        Field(
            amount, { touch("amount"); amount = it.take(18) }, stringResource(R.string.amount), Modifier.field(1),
            keyboard = KeyboardType.Decimal,
            error = if (amount.isNotBlank() && amountMinor == null) stringResource(R.string.invalid_amount) else null,
        )
        if (reading != null && untouched("amount")) {
            if (reading.amountMinor == null) Review(R.string.review_unread)
            else if (reading.doubtfulTotal) Review(R.string.review_total)
        }
        Chips(
            stringResource(R.string.currency),
            // Those of the trip first.
            (state.expenses.groupingBy { it.value.currency }.eachCount().entries.sortedByDescending { it.value }.map { it.key } +
                base + currency + commonCurrencies).filter { it.length == 3 }.distinct(),
            selected = { it == currency },
            text = { it },
            onClick = ::chooseCurrency,
        )
        Field(
            currency, { chooseCurrency(it.filter(Char::isLetter).take(3).uppercase()) },
            stringResource(R.string.currency_code),
            error = if (!Money.isCurrency(currency)) stringResource(R.string.invalid_currency) else null,
            capitalization = KeyboardCapitalization.Characters,
        )
        if (reading != null && reading.currency == null && untouched("currency")) Review(R.string.review_unread)
        if (currency != base && Money.isCurrency(currency)) {
            Field(
                rate, { touch("rate"); rateDate = null; rate = it.take(18) }, stringResource(R.string.rate, base, currency),
                keyboard = KeyboardType.Decimal,
                error = if (rate.isNotBlank() && parsedRate == null) stringResource(R.string.invalid_rate) else null,
            )
            if (converted != null && amountMinor != null) {
                val date = rateDate
                Text(
                    if (date == null) {
                        stringResource(R.string.converted, Money.format(converted, base))
                    } else {
                        stringResource(
                            R.string.rate_line, shortDate(date), Money.formatNumber(amountMinor, currency), currency,
                            Money.format(converted, base),
                        )
                    },
                    style = Type.bold,
                )
            }
        }
        LinesSection(
            state = state,
            lines = lines,
            onChange = { touch("lines"); lines = it },
            shown = linesShown,
            onShow = { linesShown = it },
            currency = currency,
            totalMinor = amountMinor,
            participants = selected,
            looking = lookingForLines,
            categories = set,
            drafts = drafts.keys,
            onNewCategory = { making = it },
            onChangeDraft = { making = it },
        )
        CategoryChips(
            stringResource(R.string.category), set, drafts.keys, category,
            onSelect = { code -> code?.let { touch("category"); category = it } },
            onNew = { making = "" },
            onChangeDraft = { making = it },
        )
        if (reading != null && reading.category == null && reading.suggestedCategory == null && untouched("category")) {
            Review(R.string.review_category)
        }
        Chips(
            stringResource(R.string.payer), state.members,
            selected = { it.id == payer },
            text = { it.value.name },
            onClick = { touch("payer"); payer = it.id },
        )
        Chips(
            stringResource(R.string.participants), state.members,
            selected = { it.id in selected },
            text = { it.value.name },
            onClick = {
                touch("participants")
                participants = (if (it.id in selected) selected - it.id else selected + it.id).joinToString(",")
            },
        )
        if (selected.isEmpty()) {
            Text(stringResource(R.string.participants_required), style = Type.small, color = Theme.colors.berryAccent)
        }
        DateField(
            stringResource(R.string.day), day, { touch("day"); day = it }, Modifier.field(2),
            tripDays = TripState.dateRange(state.trip.value.startDate, state.trip.value.endDate),
        )
        if (reading != null && reading.date == null && untouched("day")) Review(R.string.review_day)
        if (!linesValid) {
            Text(stringResource(R.string.lines_incomplete), style = Type.small, color = Theme.colors.berryAccent)
        }
        PrimaryButton(
            stringResource(R.string.save),
            onClick = { if (alreadyConfirmed) warning = true else save() },
            enabled = valid,
            modifier = Modifier.fillMaxWidth(),
        )
        if (onDiscardReceipt != null) {
            SecondaryButton(stringResource(R.string.discard_receipt), { discarding = true }, Modifier.fillMaxWidth())
        }
    }
    val ticket = initial.receiptMediaId
    if (enlarged && ticket != null) {
        Dialog(onDismissRequest = { enlarged = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            MediaImage(
                ticket, stringResource(R.string.receipt_image),
                Modifier.fillMaxSize().background(Theme.colors.viewer)
                    .clickable(onClickLabel = stringResource(R.string.close)) { enlarged = false },
                full = true, contentScale = ContentScale.Fit,
            )
        }
    }
    making?.let { target ->
        val changing = drafts[target]
        CategoryDialog(
            stringResource(if (changing == null) R.string.category_new_title else R.string.category_edit),
            initial = changing ?: remember(target) { newCategory("", set) },
            taken = { set.match(it, excluding = target) != null },
            onSave = { made ->
                if (changing != null) {
                    drafts = drafts + (target to made)
                } else {
                    val id = newId()
                    drafts = drafts + (id to made)
                    if (target.isEmpty()) {
                        touch("category")
                        category = id
                    } else {
                        touch("lines")
                        lines = lines.map { if (it.id == target) it.copy(category = id) else it }
                    }
                }
                making = null
            },
            onDismiss = { making = null },
        )
    }
    if (warning) {
        ConfirmDialog(
            stringResource(R.string.duplicate_title), stringResource(R.string.duplicate_text),
            stringResource(R.string.save_anyway), { warning = false; save() }, { warning = false },
        )
    }
    if (discarding && onDiscardReceipt != null) {
        ConfirmDialog(
            stringResource(R.string.delete_confirm_title), stringResource(R.string.delete_confirm_text),
            stringResource(R.string.discard_receipt), { discarding = false; onDiscardReceipt() }, { discarding = false },
        )
    }
}


/** A field the reading could not fill: it must not pass for one it did. */
@Composable
private fun Review(text: Int) {
    Text(stringResource(text), style = Type.small, color = Theme.colors.berryAccent)
}
