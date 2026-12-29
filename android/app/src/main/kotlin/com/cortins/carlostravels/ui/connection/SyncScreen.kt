package com.cortins.carlostravels.ui.connection

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.connection.ConnectionState
import com.cortins.carlostravels.data.connection.GroupStatus
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.sync.Amount
import com.cortins.carlostravels.data.sync.Load
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.SyncProgress
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.IconAction
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.motion.Entrance
import com.cortins.carlostravels.ui.motion.LocalReducedMotion
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.entering
import com.cortins.carlostravels.ui.motion.rememberPlay
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

/** Whether the person may switch the wifi off, which is what the screen is for. */
enum class Answer { KEEP_WIFI, KEEP, DONE, LATER, WAITING_WIFI, CHECKING, NEVER }

private fun SyncProgress.upLeft() = up(Load.CHANGES).left + up(Load.PHOTOS).left

private fun SyncProgress.originalsLeft() = up(Load.ORIGINALS).left

private fun SyncProgress.downLeft() = down.values.sumOf { it.left }

private fun originalsHeld(state: ConnectionState) = state.wifiOnly && state.metered

/** "Ya puedes desconectar" needs everything confirmed and nothing known to be coming. */
fun answer(state: ConnectionState, progress: SyncProgress): Answer {
    val up = progress.upLeft()
    val originals = progress.originalsLeft()
    val down = progress.downLeft()
    val nothing = up == 0 && originals == 0 && down == 0 && state.pending == 0
    return when {
        nothing && (progress.running || !state.counted) -> Answer.CHECKING
        nothing && state.lastSync == null -> Answer.NEVER
        // Changes dated ahead are waiting on the other side.
        nothing && state.problem != Problem.CLOCK -> Answer.DONE
        !state.online -> Answer.LATER
        up == 0 && down == 0 && originals > 0 && originalsHeld(state) -> Answer.WAITING_WIFI
        !progress.running && state.problem != null -> Answer.LATER
        state.metered -> Answer.KEEP
        else -> Answer.KEEP_WIFI
    }
}

/** From the one that least allows switching the wifi off to the one that does. */
private val urgency = listOf(
    Answer.KEEP_WIFI, Answer.KEEP, Answer.CHECKING, Answer.LATER, Answer.WAITING_WIFI, Answer.NEVER, Answer.DONE,
)

/**
 * The group that says whether the wifi may go: the worst off of those that share. "Ya puedes
 * desconectar" is only said when that one is done, so all are. Null when none shares.
 */
fun behind(groups: List<GroupStatus>): GroupStatus? = groups.filter { it.state.kind != Kind.LOCAL }
    .minByOrNull { urgency.indexOf(answer(it.state, it.progress)) }

private fun total(groups: List<GroupStatus>): SyncProgress {
    fun sum(all: List<Map<Load, Amount>>) = Load.entries.mapNotNull { load ->
        val amounts = all.mapNotNull { it[load] }
        if (amounts.isEmpty()) null else load to amounts.fold(Amount(), Amount::plus)
    }.toMap()
    return SyncProgress(
        up = sum(groups.map { it.progress.up }), down = sum(groups.map { it.progress.down }),
        running = groups.any { it.progress.running },
        // Never more than what the least advanced one says.
        upFraction = groups.mapNotNull { it.progress.upFraction }.minOrNull(),
        downFraction = groups.mapNotNull { it.progress.downFraction }.minOrNull(),
    )
}

/** With several groups that share, what is said names the one it is about. */
@Composable
private fun named(group: GroupStatus, several: Boolean, text: String): String =
    if (several) stringResource(R.string.sync_group, group.group.name, text) else text

/** The small notice for the whole phone: the first group that has something to say. */
@Composable
fun phoneNotice(groups: List<GroupStatus>): String? {
    val shared = groups.filter { it.state.kind != Kind.LOCAL }
    var first: String? = null
    for (group in shared) {
        val text = noticeText(group.state, group.progress) ?: continue
        val line = named(group, shared.size > 1, text)
        if (first == null) first = line
    }
    return first
}

@Composable
private fun originals(count: Int) = pluralStringResource(R.plurals.sync_originals, count, count)

/** "36 fotos (180 MB)": what is moving, leaving out originals that wait for wifi. */
@Composable
private fun missing(state: ConnectionState, progress: SyncProgress): String {
    val context = LocalContext.current
    val moving = if (originalsHeld(state)) Amount() else progress.up(Load.ORIGINALS)
    val photos = progress.up(Load.PHOTOS).left + progress.down(Load.PHOTOS).left
    val changes = maxOf(progress.up(Load.CHANGES).left, state.pending, 1)
    val what = when {
        photos > 0 -> pluralStringResource(R.plurals.sync_photos, photos, photos)
        moving.left > 0 -> originals(moving.left)
        else -> pluralStringResource(R.plurals.sync_changes, changes, changes)
    }
    val bytes = progress.up(Load.PHOTOS).leftBytes + moving.leftBytes
    return if (bytes > 0) {
        stringResource(R.string.sync_sized, what, Formatter.formatShortFileSize(context, bytes))
    } else {
        what
    }
}

@Composable
fun answerText(state: ConnectionState, progress: SyncProgress): String = when (answer(state, progress)) {
    Answer.KEEP_WIFI -> stringResource(R.string.sync_keep_wifi, missing(state, progress))
    Answer.KEEP -> stringResource(R.string.sync_keep, missing(state, progress))
    Answer.DONE -> stringResource(R.string.sync_done)
    Answer.LATER -> {
        val left = progress.originalsLeft()
        val only = left > 0 && progress.upLeft() == 0 && progress.downLeft() == 0
        stringResource(R.string.sync_later) +
            if (only) " " + stringResource(R.string.sync_later_originals, originals(left)) else ""
    }
    Answer.WAITING_WIFI -> stringResource(R.string.sync_wifi, originals(progress.originalsLeft()))
    Answer.CHECKING -> stringResource(R.string.sync_checking)
    Answer.NEVER -> stringResource(R.string.sync_never)
}

/** The few words of the small notice; null while nothing moves or waits. */
@Composable
fun noticeText(state: ConnectionState, progress: SyncProgress): String? {
    if (state.kind == Kind.LOCAL) return null
    val held = originalsHeld(state)
    val up = progress.up.filterKeys { !(held && it == Load.ORIGINALS) }.values.fold(Amount(), Amount::plus)
    val down = progress.down.values.fold(Amount(), Amount::plus)
    if (progress.running) {
        return when {
            up.left > 0 -> stringResource(R.string.sync_notice_up, up.done, up.total)
            down.left > 0 -> stringResource(R.string.sync_notice_down, down.done, down.total)
            else -> null
        }
    }
    return when {
        state.pending > 0 && !state.online -> stringResource(
            R.string.status_with, stringResource(R.string.status_offline),
            pluralStringResource(R.plurals.status_pending, state.pending, state.pending),
        )
        held && progress.upLeft() == 0 && progress.originalsLeft() > 0 ->
            stringResource(R.string.sync_wifi, originals(progress.originalsLeft()))
        state.pending > 0 -> pluralStringResource(R.plurals.status_pending, state.pending, state.pending)
        down.left > 0 -> stringResource(
            R.string.sync_notice_missing, pluralStringResource(R.plurals.sync_photos, down.left, down.left),
        )
        else -> null
    }
}

/** What the trip screens show above their tabs; set by the app around them. */
val LocalSyncNotice = staticCompositionLocalOf<@Composable () -> Unit> { {} }

@Composable
fun SyncNotice(text: String, onOpen: () -> Unit) {
    Text(
        text,
        style = Type.small, color = Theme.colors.ink,
        modifier = Modifier.fillMaxWidth().background(Theme.colors.card)
            .clickable(role = Role.Button, onClick = onOpen)
            .heightIn(min = 48.dp).padding(horizontal = 20.dp, vertical = 15.dp),
    )
}

@Composable
fun SyncScreen(groups: List<GroupStatus>, sync: () -> Unit, close: () -> Unit) {
    BackHandler(onBack = close)
    val shared = groups.filter { it.state.kind != Kind.LOCAL }
    val worst = behind(groups) ?: GroupStatus(Group("", ""), ConnectionState())
    val progress = total(shared)
    val answer = answer(worst.state, worst.progress)
    Column(Modifier.fillMaxSize().background(Theme.colors.paper).windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(AppIcons.Back, stringResource(R.string.connection_back), close)
            Text(
                stringResource(R.string.sync_title),
                style = Type.heading(26),
                modifier = Modifier.padding(start = 8.dp).semantics { heading() },
            )
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            NotebookCard(color = Theme.colors.sun, tape = true, rotation = -0.8f) {
                val text = answerText(worst.state, worst.progress)
                Text(
                    if (answer == Answer.DONE) text else named(worst, shared.size > 1, text),
                    style = Type.heading(22), color = Theme.colors.onSun,
                )
            }
            // Announced only when the situation changes, never for each photo.
            Text(
                stringResource(
                    when (answer) {
                        Answer.DONE -> R.string.sync_label_done
                        Answer.KEEP, Answer.KEEP_WIFI, Answer.CHECKING -> R.string.sync_label_moving
                        else -> R.string.sync_label_waiting
                    },
                ),
                style = Type.hand(22), color = Theme.colors.berryAccent,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Journey(progress, done = answer == Answer.DONE)
            Direction(R.string.sync_up, progress.up, progress.upFraction)
            Direction(R.string.sync_down, progress.down, progress.downFraction)
            for (group in shared) {
                val problem = group.state.problem ?: continue
                if (group.progress.running) continue
                CompositionLocalProvider(
                    LocalGroupKind provides group.group.kind, LocalGroupAccount provides group.state.account,
                ) {
                    Text(named(group, shared.size > 1, problemText(problem)), style = Type.body, color = Theme.colors.muted)
                }
            }
            if (answer != Answer.DONE) {
                Text(stringResource(R.string.sync_safe), style = Type.small, color = Theme.colors.muted)
            }
            PrimaryButton(stringResource(R.string.sync_now), sync, Modifier.fillMaxWidth(), enabled = !progress.running)
        }
    }
}

/** Photo stickers on their way from this phone to the shared notebook, and a stamp at the end. */
@Composable
private fun Journey(progress: SyncProgress, done: Boolean) {
    val moving = progress.running && progress.upLeftOrDown() && !LocalReducedMotion.current
    val down = progress.upLeft() + progress.originalsLeft() == 0 && progress.downLeft() > 0
    val travel = if (moving) {
        val transition = rememberInfiniteTransition(label = "journey")
        val value by transition.animateFloat(
            0f, 1f, infiniteRepeatable(tween(Motion.COLLAGE * 2, easing = LinearEasing), RepeatMode.Restart),
            label = "journey",
        )
        value
    } else {
        0.25f
    }
    // Decoration: the words around it say the same.
    Column(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(72.dp)) {
            val width = maxWidth - 44.dp
            if (!done) {
                repeat(3) { index ->
                    val at = (travel + index / 3f) % 1f
                    val x = width * (if (down) 1f - at else at)
                    Box(
                        Modifier.offset(x = x, y = (14 + 10 * (index % 2)).dp).rotate(index * 9f - 8f)
                            .size(40.dp, 46.dp).shadow(3.dp, RectangleShape).background(Theme.colors.photoFrame)
                            .padding(start = 4.dp, top = 4.dp, end = 4.dp, bottom = 10.dp).background(Theme.colors.sky),
                    )
                }
            } else {
                val appear = rememberPlay(true, Motion.STAMP)
                Text(
                    stringResource(R.string.sync_stamp),
                    style = Type.heading(24), color = Theme.colors.berryAccent,
                    modifier = Modifier.align(Alignment.Center).entering(appear, Entrance.STAMP).rotate(-6f)
                        .border(3.dp, Theme.colors.berryAccent, RoundedCornerShape(10.dp))
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.sync_from), style = Type.hand(20), color = Theme.colors.muted)
            Text(stringResource(R.string.sync_to), style = Type.hand(20), color = Theme.colors.muted)
        }
    }
}

private fun SyncProgress.upLeftOrDown() = upLeft() + originalsLeft() + downLeft() > 0

@Composable
private fun Direction(title: Int, amounts: Map<Load, Amount>, fraction: Float?) {
    val shown = Load.entries.mapNotNull { load -> amounts[load]?.takeIf { it.total > 0 }?.let { load to it } }
    if (shown.isEmpty()) return
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    val name = stringResource(title)
    NotebookCard {
        Text(name, style = Type.heading(18), modifier = Modifier.semantics { heading() })
        if (fraction != null) {
            Box(
                Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(Theme.colors.line)
                    .semantics {
                        contentDescription = name
                        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    },
            ) {
                Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(Theme.colors.teal))
            }
        }
        for ((load, amount) in shown) {
            val label = stringResource(
                when (load) {
                    Load.CHANGES -> R.string.sync_load_changes
                    Load.PHOTOS -> R.string.sync_load_photos
                    Load.ORIGINALS -> R.string.sync_load_originals
                },
            )
            val count = stringResource(R.string.sync_count, amount.done, amount.total)
            val bytes = if (amount.bytes > 0) {
                " · " + stringResource(R.string.sync_bytes, size(amount.doneBytes), size(amount.bytes))
            } else {
                ""
            }
            Text(stringResource(R.string.sync_row, label, count) + bytes, style = Type.body, color = Theme.colors.ink)
        }
    }
}
