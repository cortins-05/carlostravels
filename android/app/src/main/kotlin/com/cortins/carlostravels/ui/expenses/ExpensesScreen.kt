package com.cortins.carlostravels.ui.expenses

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Ledger
import com.cortins.carlostravels.domain.Money
import com.cortins.carlostravels.domain.PendingReceipt
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.receipts.ModelDownload
import com.cortins.carlostravels.receipts.ModelStatus
import com.cortins.carlostravels.receipts.ReadingNote
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.CategoryTag
import com.cortins.carlostravels.ui.components.EmptyState
import com.cortins.carlostravels.ui.components.MediaImage
import com.cortins.carlostravels.ui.components.MemberDot
import com.cortins.carlostravels.ui.components.PaperCard
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.ReadingLine
import com.cortins.carlostravels.ui.components.ScreenTitle
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.components.atMostShare
import com.cortins.carlostravels.ui.components.dottedLineBelow
import com.cortins.carlostravels.ui.motion.CountingAmount
import com.cortins.carlostravels.ui.motion.Entrance
import com.cortins.carlostravels.ui.motion.LocalReducedMotion
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.entrance
import com.cortins.carlostravels.ui.theme.OnSun
import com.cortins.carlostravels.ui.theme.Tabular
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

data class ReaderUi(
    val status: ModelStatus = ModelStatus.UNAVAILABLE,
    /** While the model is being downloaded here. */
    val download: ModelDownload? = null,
    /** The last download did not finish. */
    val downloadFailed: Boolean = false,
    /** Ticket being read right now because this phone just photographed it. */
    val reading: String? = null,
    /** Ticket whose total is read and whose lines are still being looked for. */
    val readingLines: String? = null,
    /** What happened with each ticket this phone tried to read. */
    val notes: Map<String, String> = emptyMap(),
)

class ExpensesActions(
    val openExpense: (String) -> Unit = {},
    val addManual: () -> Unit = {},
    val photograph: () -> Unit = {},
    val chooseReceipt: () -> Unit = {},
    val categories: () -> Unit = {},
    val review: (String) -> Unit = {},
    val fillByHand: (String) -> Unit = {},
    val downloadModel: () -> Unit = {},
    val reread: (String) -> Unit = {},
)

@Composable
fun ExpensesScreen(state: TripState, reader: ReaderUi, actions: ExpensesActions, modifier: Modifier = Modifier) {
    val base = state.trip.value.baseCurrency
    val totals = state.totals
    val someone = stringResource(R.string.someone)
    fun name(id: String) = state.membersById[id]?.name ?: someone

    Column(modifier.fillMaxSize()) {
        ScreenTitle(
            stringResource(R.string.expenses_title),
            if (totals.perPersonMinor != null) {
                stringResource(R.string.shared_by_all, state.members.size)
            } else {
                stringResource(R.string.shared_by_some)
            },
        )
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.duplicatedReceipts.isNotEmpty()) {
                item(key = "duplicates") {
                    Text(
                        stringResource(R.string.duplicate_warning),
                        style = Type.bold, color = Theme.colors.onFill,
                        modifier = Modifier.fillMaxWidth().background(Theme.colors.berry, RoundedCornerShape(8.dp)).padding(12.dp),
                    )
                }
            }
            if (state.expenses.isEmpty()) {
                item(key = "empty") {
                    EmptyState(stringResource(R.string.expenses_empty_title), stringResource(R.string.expenses_empty_text))
                }
            } else {
                item(key = "bill") { Bill(state, ::name, actions.openExpense) }
                item(key = "settle") {
                    OnSun {
                        Column(
                            Modifier.fillMaxWidth().rotate(-0.4f).background(Theme.colors.sun).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                stringResource(R.string.settle_title),
                                style = Type.heading(19),
                                modifier = Modifier.semantics { heading() },
                            )
                            if (totals.transfers.isEmpty()) Text(stringResource(R.string.settle_nothing), style = Type.body)
                            val gives = stringResource(R.string.gives_to)
                            totals.transfers.forEach { transfer ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        transferText(name(transfer.fromId), gives, name(transfer.toId)),
                                        style = Type.body, modifier = Modifier.weight(1f),
                                    )
                                    Text(Money.format(transfer.amountMinor, base), style = Type.bold)
                                }
                            }
                        }
                    }
                }
            }
            if (totals.totalMinor != 0L) {
                item(key = "breakdown") { Column { Breakdown(state, ::name, actions.categories) } }
            }
            // Above the tickets: it is what unblocks reading them.
            if (reader.status == ModelStatus.DOWNLOADABLE || reader.status == ModelStatus.DOWNLOADING) {
                item(key = "model") { ModelCard(reader, actions.downloadModel) }
            }
            if (state.pending.isNotEmpty()) {
                item(key = "pending-title") {
                    Column {
                        Text(
                            stringResource(R.string.pending_title),
                            style = Type.heading(20),
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            pluralStringResource(R.plurals.pending_not_counted, state.pending.size, state.pending.size),
                            style = Type.small, color = Theme.colors.muted,
                        )
                    }
                }
                items(state.pending, key = { it.receipt.id }) { pending ->
                    PendingCard(pending, name(pending.receipt.value.authorId), reader, actions)
                }
            }
            item(key = "more") {
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SecondaryButton(stringResource(R.string.add_expense_manual), actions.addManual, icon = AppIcons.Plus)
                    SecondaryButton(stringResource(R.string.choose_receipt), actions.chooseReceipt, icon = AppIcons.Image)
                    if (totals.totalMinor == 0L) SecondaryButton(stringResource(R.string.categories), actions.categories)
                }
            }
        }
        PrimaryButton(
            stringResource(R.string.photograph_receipt),
            onClick = actions.photograph,
            icon = AppIcons.Camera,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp),
        )
    }
}

private fun transferText(from: String, gives: String, to: String): AnnotatedString = buildAnnotatedString {
    val strong = SpanStyle(fontWeight = FontWeight.ExtraBold)
    withStyle(strong) { append(from) }
    append(" $gives ")
    withStyle(strong) { append(to) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Bill(state: TripState, name: (String) -> String, onOpen: (String) -> Unit) {
    val base = state.trip.value.baseCurrency
    val totals = state.totals
    Column(
        Modifier.fillMaxWidth().shadow(6.dp, RectangleShape).background(Theme.colors.card)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                stringResource(R.string.trip_total), style = Type.bold,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
            CountingAmount(
                "total:${state.trip.id}:$base", totals.totalMinor, { Money.format(it, base) }, Type.heading(36),
            )
        }
        totals.perPersonMinor?.let {
            Text(stringResource(R.string.per_person, Money.format(it, base)), style = Type.small, color = Theme.colors.muted)
        }
        val unconvertible = stringResource(R.string.amount_unconvertible)
        state.expenses.forEach { expense ->
            // Each line opens its expense, so it is a full 48 dp target.
            Row(
                Modifier.fillMaxWidth().entrance(expense.id, Entrance.TICKET).heightIn(min = 48.dp).dottedLineBelow(Theme.colors.dotted)
                    .clickable(role = Role.Button) { onOpen(expense.id) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(Dates.short(expense.value.day)) }
                        append(" · ${expense.value.title}")
                    },
                    style = Type.body.copy(fontSize = 14.sp),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${name(expense.value.payerId)} · " +
                        (Ledger.baseAmount(expense.value, base)?.let { Money.formatNumber(it, base) } ?: unconvertible),
                    style = Type.bold.copy(fontSize = 14.sp),
                    textAlign = TextAlign.End,
                    modifier = Modifier.atMostShare(0.6f),
                )
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            state.members.forEach { member ->
                Column(Modifier.padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        stringResource(R.string.paid_by, member.value.name),
                        style = Type.small, color = Theme.colors.muted, textAlign = TextAlign.Center,
                    )
                    Text(Money.formatNumber(totals.paidByMember[member.id] ?: 0L, base), style = Type.bold)
                }
            }
        }
    }
}

/** Where the money went and what falls to each person, on the same paper as the bill. */
@Composable
private fun Breakdown(state: TripState, name: (String) -> String, onCategories: () -> Unit) {
    val base = state.trip.value.baseCurrency
    val totals = state.totals
    PaperCard(R.string.by_category) {
        val order = compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { state.categories.active.indexOf(it.key) }
        totals.byCategory.entries.filter { it.value != 0L }.sortedWith(order).forEach { (category, amount) ->
            val shown = state.categories[category]
            Figure(shown.name, Money.formatNumber(amount, base)) { CategoryTag(shown) }
        }
        SecondaryButton(stringResource(R.string.categories), onCategories, Modifier.padding(top = 8.dp))
    }
    PaperCard(R.string.by_person, Modifier.padding(top = 12.dp)) {
        // Someone removed from the trip still has their part.
        val people = (state.members.map { it.id } + totals.consumedByMember.keys.sorted()).distinct()
        people.forEach { id ->
            val amount = totals.consumedByMember[id] ?: 0L
            if (id in state.membersById || amount != 0L) {
                Figure(name(id), Money.formatNumber(amount, base)) { MemberDot(state.membersById[id]) }
            }
        }
    }
}

@Composable
private fun Figure(label: String, amount: String, leading: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).dottedLineBelow(Theme.colors.dotted).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading?.invoke()
        Text(label, style = Type.body.copy(fontSize = 14.sp), modifier = Modifier.weight(1f))
        Text(
            amount, style = Type.bold.copy(fontSize = 14.sp).merge(Tabular), textAlign = TextAlign.End,
            modifier = Modifier.atMostShare(0.6f),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PendingCard(pending: PendingReceipt, author: String, reader: ReaderUi, actions: ExpensesActions) {
    val readingNow = reader.reading == pending.receipt.id
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Theme.colors.card).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp)) {
                MediaImage(pending.receipt.value.mediaId, stringResource(R.string.receipt_image), Modifier.fillMaxSize())
                if (readingNow && !LocalReducedMotion.current) ScanLine()
            }
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.receipt_of, author, Dates.short(pending.receipt.value.day)),
                    style = Type.bold,
                )
                Text(
                    stringResource(
                        when {
                            readingNow -> R.string.pending_reading
                            pending.state == PendingReceipt.State.READY -> R.string.pending_ready
                            pending.state == PendingReceipt.State.FAILED -> R.string.pending_failed
                            // Nothing is shared between phones yet: only this one can read it.
                            reader.status == ModelStatus.AVAILABLE -> R.string.pending_to_read
                            reader.status == ModelStatus.DOWNLOADABLE -> R.string.pending_needs_download
                            reader.status == ModelStatus.DOWNLOADING -> R.string.pending_downloading
                            else -> R.string.pending_by_hand
                        },
                    ),
                    style = Type.small,
                    color = if (pending.state == PendingReceipt.State.READY) Theme.colors.tealAccent else Theme.colors.muted,
                )
            }
        }
        reader.notes[pending.receipt.id]?.let(ReadingNote::decode)?.let { (note, _) ->
            if (!readingNow) ReadingLine(note)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (pending.state == PendingReceipt.State.READY) {
                PrimaryButton(stringResource(R.string.review_receipt), { actions.review(pending.receipt.id) }, color = Theme.colors.teal)
            }
            SecondaryButton(stringResource(R.string.fill_by_hand), { actions.fillByHand(pending.receipt.id) })
            if (pending.state != PendingReceipt.State.WAITING && reader.status == ModelStatus.AVAILABLE && reader.reading == null) {
                SecondaryButton(stringResource(R.string.reread), { actions.reread(pending.receipt.id) })
            }
        }
    }
}

/** Runs over the ticket while it is really being read. */
@Composable
private fun ScanLine() {
    val position = rememberInfiniteTransition(label = "scan").animateFloat(
        0f, 1f, infiniteRepeatable(tween(Motion.SCAN), RepeatMode.Reverse), label = "line",
    )
    val color = Theme.colors.berryAccent
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth().height(3.dp)
                .graphicsLayer { translationY = position.value * 53.dp.toPx() }.background(color),
        )
    }
}

@Composable
private fun ModelCard(reader: ReaderUi, onDownload: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Theme.colors.sky).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val download = reader.download
        if (download != null || (reader.status == ModelStatus.DOWNLOADING && !reader.downloadFailed)) {
            Text(stringResource(R.string.model_downloading), style = Type.bold)
            DownloadBar(download?.fraction)
            val total = download?.total
            Text(
                when {
                    download == null -> ""
                    total != null -> stringResource(
                        R.string.model_progress, megabytes(download.done), megabytes(total),
                        megabytes(total - download.done), (download.fraction!! * 100).roundToInt(),
                    )
                    else -> stringResource(R.string.model_progress_unknown, megabytes(download.done))
                },
                style = Type.small,
            )
        } else if (reader.downloadFailed) {
            Text(stringResource(R.string.model_download_failed), style = Type.body)
            SecondaryButton(stringResource(R.string.model_retry), onDownload)
        } else {
            Text(stringResource(R.string.model_downloadable), style = Type.body)
            SecondaryButton(stringResource(R.string.model_download), onDownload)
        }
    }
}

private fun megabytes(bytes: Long): String =
    NumberFormat.getIntegerInstance(Locale.forLanguageTag("es-ES")).format(bytes / (1024 * 1024))

/** A strip of paper filling with ink. Without a total, a piece of it that goes to and fro. */
@Composable
private fun DownloadBar(fraction: Float?) {
    val still = LocalReducedMotion.current
    val position = if (fraction == null && !still) {
        rememberInfiniteTransition(label = "download").animateFloat(
            0f, 0.7f, infiniteRepeatable(tween(Motion.SCAN), RepeatMode.Reverse), label = "piece",
        ).value
    } else {
        0.35f
    }
    val track = Theme.colors.card
    val ink = Theme.colors.tealAccent
    val edge = Theme.colors.controlBorder
    Canvas(
        Modifier.fillMaxWidth().height(14.dp).semantics {
            progressBarRangeInfo = fraction?.let { ProgressBarRangeInfo(it, 0f..1f) } ?: ProgressBarRangeInfo.Indeterminate
        },
    ) {
        val round = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = round)
        val width = size.width * (fraction ?: 0.3f)
        val start = if (fraction == null) size.width * position else 0f
        if (width > 0f) drawRoundRect(ink, Offset(start, 0f), Size(width, size.height), round)
        drawRoundRect(edge, cornerRadius = round, style = Stroke(1.dp.toPx()))
    }
}
