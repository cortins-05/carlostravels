package com.cortins.carlostravels.ui.edit

import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.remember
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Money
import com.cortins.carlostravels.domain.ReceiptProposal
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.ui.components.Chips
import com.cortins.carlostravels.ui.components.ConfirmDialog
import com.cortins.carlostravels.ui.components.DateField
import com.cortins.carlostravels.ui.components.EditorScreen
import com.cortins.carlostravels.ui.components.Field
import com.cortins.carlostravels.ui.components.MediaImage
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.components.discardGuard
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.rememberProgress
import com.cortins.carlostravels.ui.theme.Palette
import com.cortins.carlostravels.ui.theme.Type

/** Where the values of the form came from, to tell the person how much to trust them. */
enum class Prefill { NONE, AI_PROPOSAL, OCR_HINT }

/** Fields filled one by one after reading a ticket. */
private const val FIELDS = 3

private val commonCurrencies = listOf("EUR", "USD", "GBP", "CHF", "JPY", "MAD")

fun categoryLabel(category: String): Int = when (category) {
    Category.FOOD -> R.string.category_food
    Category.TRANSPORT -> R.string.category_transport
    Category.LODGING -> R.string.category_lodging
    Category.ACTIVITIES -> R.string.category_activities
    Category.SHOPPING -> R.string.category_shopping
    else -> R.string.category_other
}

/** The starting values of a form filled from a reading; doubtful fields stay empty. */
fun expenseFrom(blank: Expense, proposal: ReceiptProposal, baseCurrency: String): Expense = blank.copy(
    title = proposal.merchant.orEmpty(),
    amountMinor = proposal.amountMinor ?: 0,
    currency = proposal.currency ?: baseCurrency,
    rateToBase = if ((proposal.currency ?: baseCurrency) == baseCurrency) "1" else "",
    category = proposal.category ?: blank.category,
    day = proposal.date ?: blank.day,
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
) {
    val base = state.trip.value.baseCurrency
    var concept by rememberSaveable { mutableStateOf(initial.title) }
    var amount by rememberSaveable {
        mutableStateOf(if (initial.amountMinor == 0L) "" else Money.toInput(initial.amountMinor, initial.currency))
    }
    var currency by rememberSaveable { mutableStateOf(initial.currency) }
    var rate by rememberSaveable { mutableStateOf(initial.rateToBase.replace('.', ',')) }
    var category by rememberSaveable { mutableStateOf(initial.category) }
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
    val close = discardGuard(touched != ",", onClose)
    BackHandler(onBack = close)

    fun chooseCurrency(code: String) {
        touch("currency")
        // Choosing the currency already there must not erase the rate.
        if (code == currency) return
        currency = code
        rate = if (code == base) "1" else ""
    }

    LaunchedEffect(hint) {
        if (hint == null || hintApplied) return@LaunchedEffect
        hintApplied = true
        if (untouched("concept") && concept.isBlank()) concept = hint.merchant.orEmpty()
        // An amount only makes sense in its own currency.
        if (untouched("amount") && amount.isBlank() && hint.amountMinor != null &&
            (untouched("currency") || hint.currency == null || hint.currency == currency)
        ) {
            hint.currency?.let {
                if (it != currency) {
                    currency = it
                    rate = if (it == base) "1" else ""
                }
            }
            amount = Money.toInput(hint.amountMinor, currency)
        }
        if (untouched("day")) hint.date?.let { day = it }
        if (untouched("category")) hint.category?.let { category = it }
    }

    val selected = participants.split(',').filter { it.isNotEmpty() }.toSet()
    val amountMinor = Money.parse(amount, currency)?.takeIf { it > 0 }
    val parsedRate = if (currency == base) "1" else Money.parseRate(rate)
    val converted = if (amountMinor != null && parsedRate != null && Money.isCurrency(currency)) {
        runCatching { Money.toBase(amountMinor, currency, parsedRate, base) }.getOrNull()
    } else {
        null
    }
    val valid = concept.isNotBlank() && converted != null && selected.isNotEmpty() && payer.isNotEmpty()

    fun save() {
        onSave(
            initial.copy(
                payerId = payer,
                title = concept.trim(),
                amountMinor = amountMinor ?: return,
                currency = currency,
                rateToBase = parsedRate ?: return,
                category = category,
                day = day,
                participantIds = selected.sorted(),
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
            Text(stringResource(notice), style = Type.bold, modifier = Modifier.fillMaxWidth().background(Palette.Sun).padding(12.dp))
        }
        initial.receiptMediaId?.let {
            MediaImage(
                it, stringResource(R.string.receipt_image),
                Modifier.fillMaxWidth().height(260.dp), full = true, contentScale = ContentScale.Fit,
            )
        }
        Field(
            concept, { touch("concept"); concept = it.take(80) }, stringResource(R.string.expense_title_field),
            Modifier.field(0),
        )
        Field(
            amount, { touch("amount"); amount = it.take(18) }, stringResource(R.string.amount), Modifier.field(1),
            keyboard = KeyboardType.Decimal,
            error = if (amount.isNotBlank() && amountMinor == null) stringResource(R.string.invalid_amount) else null,
        )
        Chips(
            stringResource(R.string.currency),
            (listOf(base, currency) + commonCurrencies).filter { it.length == 3 }.distinct(),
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
        if (currency != base) {
            Field(
                rate, { touch("rate"); rate = it.take(18) }, stringResource(R.string.rate, base, currency),
                keyboard = KeyboardType.Decimal,
                error = if (rate.isNotBlank() && parsedRate == null) stringResource(R.string.invalid_rate) else null,
            )
            if (converted != null) Text(stringResource(R.string.converted, Money.format(converted, base)), style = Type.bold)
        }
        Chips(
            stringResource(R.string.category), Category.all,
            selected = { it == category },
            text = { stringResource(categoryLabel(it)) },
            onClick = { touch("category"); category = it },
        )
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
            Text(stringResource(R.string.participants_required), style = Type.small, color = Palette.Berry)
        }
        DateField(stringResource(R.string.day), day, { touch("day"); day = it }, Modifier.field(2))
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
