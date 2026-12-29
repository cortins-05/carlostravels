package com.cortins.carlostravels.ui.groups

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.connection.GroupStatus
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.connection.Unsent
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.SyncException
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.Invitation
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.connection.ConnectionEntry
import com.cortins.carlostravels.ui.connection.GroupSharing
import com.cortins.carlostravels.ui.connection.LocalGroupKind
import com.cortins.carlostravels.ui.connection.OriginalsSetting
import com.cortins.carlostravels.ui.connection.problemText
import com.cortins.carlostravels.ui.family.QrCode
import com.cortins.carlostravels.ui.motion.Entrance
import com.cortins.carlostravels.ui.motion.FreshItems
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.entering
import com.cortins.carlostravels.ui.motion.entrance
import com.cortins.carlostravels.ui.motion.rememberPlay
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import kotlin.coroutines.cancellation.CancellationException

class GroupActions(
    val share: (String) -> Unit = {},
    val rename: (Group) -> Unit = {},
    val connection: () -> Unit = {},
    val progress: () -> Unit = {},
    val wifiOnly: (Boolean) -> Unit = {},
    /** What has not been uploaded yet. */
    val unsent: suspend () -> Unsent = { Unsent(0, 0, 0) },
    val leave: (removeTrips: Boolean) -> Unit = {},
    val close: () -> Unit = {},
)

/** Everything about one group: its name, where it is shared, who to invite and how to leave. */
@Composable
fun GroupScreen(
    status: GroupStatus,
    actions: GroupActions,
    sharing: GroupSharing = GroupSharing(),
    iosClientId: String? = status.state.iosClientId,
) {
    val group = status.group
    val state = status.state
    BackHandler(onBack = actions.close)
    CompositionLocalProvider(LocalGroupKind provides group.kind) {
        Sheet(stringResource(R.string.groups_title), actions.close) {
            // Joining or creating stamps the name.
            Text(group.name, style = Type.heading(32), modifier = Modifier.entrance(FreshItems.FAMILY, Entrance.STAMP))
            Text(kindName(group.kind), style = Type.hand(22), color = Theme.colors.berryAccent)
            Rename(group, actions.rename)
            ConnectionEntry(state, actions.connection)
            Invite(status, sharing, actions.share, iosClientId)
            if (state.kind != Kind.LOCAL) {
                SecondaryButton(stringResource(R.string.sync_open), actions.progress, Modifier.fillMaxWidth())
                OriginalsSetting(state.wifiOnly, actions.wifiOnly)
            }
            Leave(group, actions)
        }
    }
}

@Composable
private fun Rename(group: Group, onRename: (Group) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable(group.name) { mutableStateOf(group.name) }
    var kind by rememberSaveable(group.kind) { mutableStateOf(group.kind) }
    if (!editing) {
        TextButton(onClick = { editing = true }) { Text(stringResource(R.string.group_edit), style = Type.bold) }
        return
    }
    NameAndKind(name, kind, { name = it }, { kind = it })
    SecondaryButton(
        stringResource(R.string.group_rename),
        {
            val typed = name.trim()
            if (Invitation.isValidName(typed)) {
                onRename(Group(group.id, typed, kind))
                editing = false
            }
        },
        Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Invite(status: GroupStatus, sharing: GroupSharing, share: (String) -> Unit, iosClientId: String?) {
    val group = status.group
    val kind = status.state.kind
    var inviting by rememberSaveable { mutableStateOf(false) }
    if (!inviting) {
        PrimaryButton(stringResource(R.string.family_invite), { inviting = true }, Modifier.fillMaxWidth())
        return
    }
    // A server invitation works once: it is asked for when shown, and never stored.
    var attempt by remember { mutableIntStateOf(0) }
    val server = kind == Kind.SERVER
    var invite by remember { mutableStateOf<Result<String>?>(null) }
    if (server) {
        LaunchedEffect(attempt) {
            invite = null
            invite = runCatching { sharing.serverInvite(group.id) }.onFailure { if (it is CancellationException) throw it }
        }
    }
    val link = if (server) {
        invite?.getOrNull()
    } else {
        Invitation.https(group, drive = kind == Kind.DRIVE, iosClientId = iosClientId)
    }
    var seen by rememberSaveable { mutableStateOf(false) }
    val appear = rememberPlay(remember { !seen }, Motion.CARD)
    LaunchedEffect(Unit) { seen = true }
    if (link != null) {
        QrCode(
            link, stringResource(R.string.family_qr, group.name),
            Modifier.entering(appear, Entrance.CARD).widthIn(max = 360.dp).fillMaxWidth(),
        )
        Text(stringResource(R.string.family_invite_help), style = Type.body, color = Theme.colors.muted)
        if (server) Text(stringResource(R.string.invite_server_help), style = Type.body, color = Theme.colors.muted)
        PrimaryButton(
            stringResource(R.string.family_share), { share(link) }, icon = AppIcons.Share, modifier = Modifier.fillMaxWidth(),
        )
    } else {
        val failure = invite?.exceptionOrNull()
        Text(
            if (failure == null) stringResource(R.string.working) else problemText(
                (failure as? SyncException)?.problem ?: Problem.UNKNOWN,
            ),
            style = Type.bold,
        )
    }
    if (server) SecondaryButton(stringResource(R.string.invite_new), { attempt++ }, Modifier.fillMaxWidth())
}

@Composable
private fun Leave(group: Group, actions: GroupActions) {
    var asking by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { asking = true }) {
        Text(stringResource(R.string.group_leave), style = Type.bold, color = Theme.colors.berryAccent)
    }
    if (!asking) return
    var unsent by remember { mutableStateOf<Unsent?>(null) }
    LaunchedEffect(Unit) { unsent = actions.unsent() }
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.group_leave_title, group.name)) },
        text = {
            Column {
                Text(stringResource(R.string.group_leave_text))
                val missing = unsent
                if (missing != null && !missing.nothing) {
                    val parts = listOfNotNull(
                        missing.changes.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.sync_changes, it, it) },
                        missing.photos.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.sync_photos, it, it) },
                        missing.originals.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.sync_originals, it, it) },
                    )
                    Text(stringResource(R.string.group_leave_missing, parts.joinToString(", ")), style = Type.bold)
                }
                TextButton(onClick = { asking = false; actions.leave(false) }) {
                    Text(stringResource(R.string.group_leave_keep))
                }
                if (unsent?.nothing == true) {
                    TextButton(onClick = { asking = false; actions.leave(true) }) {
                        Text(stringResource(R.string.group_leave_remove), color = Theme.colors.berryAccent)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
