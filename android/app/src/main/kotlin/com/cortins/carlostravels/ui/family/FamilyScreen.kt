package com.cortins.carlostravels.ui.family

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.connection.ConnectionState
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.SyncException
import com.cortins.carlostravels.data.ThemeMode
import com.cortins.carlostravels.domain.Family
import com.cortins.carlostravels.domain.Invitation
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.Chips
import com.cortins.carlostravels.ui.components.Field
import com.cortins.carlostravels.ui.components.IconAction
import com.cortins.carlostravels.ui.components.PaperCard
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.connection.FamilySharing
import com.cortins.carlostravels.ui.connection.ServerJoin
import com.cortins.carlostravels.ui.connection.connectionPlace
import com.cortins.carlostravels.ui.connection.connectionSummary
import com.cortins.carlostravels.ui.connection.problemText
import com.cortins.carlostravels.ui.motion.Entrance
import com.cortins.carlostravels.ui.motion.FreshItems
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.entering
import com.cortins.carlostravels.ui.motion.entrance
import com.cortins.carlostravels.ui.motion.rememberPlay
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import kotlin.coroutines.cancellation.CancellationException

class FamilyActions(
    val create: (String) -> Unit = {},
    val join: (Family) -> Unit = {},
    /** A link to be checked and confirmed. */
    val receive: (String) -> Unit = {},
    val dismiss: () -> Unit = {},
    val scan: () -> Unit = {},
    val share: (String) -> Unit = {},
    val close: () -> Unit = {},
)

/**
 * "Mi familia". While there is an [invitation] it shows only the question about it: nobody joins
 * a family without seeing its name and saying yes.
 */
@Composable
fun FamilyScreen(
    family: Family?,
    invitation: String?,
    hasTrips: Boolean,
    actions: FamilyActions,
    themeMode: ThemeMode = ThemeMode.AUTO,
    onThemeMode: (ThemeMode) -> Unit = {},
    version: String = "",
    sharing: FamilySharing = FamilySharing(),
) {
    BackHandler(onBack = if (invitation != null) actions.dismiss else actions.close)
    Column(
        Modifier.fillMaxSize().background(Theme.colors.paper)
            .windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(AppIcons.Close, stringResource(R.string.close), actions.close)
            Text(
                stringResource(R.string.family_title),
                style = Type.heading(26),
                modifier = Modifier.padding(start = 8.dp).semantics { heading() },
            )
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (invitation != null) {
                Question(family, invitation, hasTrips, actions, sharing)
            } else {
                SectionTitle(R.string.section_family)
                OurFamily(family, actions, sharing)
                sharing.entry()
                SectionTitle(R.string.section_phone)
                Appearance(themeMode, onThemeMode)
                sharing.phone()
                WhereTheDataIs(sharing.state)
                About(version)
                // The first run offers the family: this is how to go on without one.
                if (family == null) {
                    TextButton(onClick = actions.close) {
                        Text(stringResource(R.string.family_later), style = Type.bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun OurFamily(family: Family?, actions: FamilyActions, sharing: FamilySharing) {
    var inviting by rememberSaveable { mutableStateOf(false) }
    var pasting by rememberSaveable { mutableStateOf(false) }

    Text(
        stringResource(
            when (sharing.state.kind) {
                Kind.LOCAL -> R.string.family_not_shared
                Kind.DRIVE -> R.string.family_shared_drive
                Kind.SERVER -> R.string.family_shared_server
            },
        ),
        style = Type.bold, color = Theme.colors.onSun,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Theme.colors.sun).padding(14.dp),
    )
    if (family == null) {
        var name by rememberSaveable { mutableStateOf("") }
        Text(stringResource(R.string.family_intro), style = Type.body, color = Theme.colors.muted)
        Field(
            name,
            { if (it.codePointCount(0, it.length) <= Invitation.MAX_NAME_POINTS) name = it },
            stringResource(R.string.family_name),
            capitalization = KeyboardCapitalization.Words,
        )
        PrimaryButton(
            stringResource(R.string.family_create),
            onClick = { actions.create(name.trim()) },
            enabled = Invitation.isValidName(name.trim()),
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        // Joining or creating stamps the name of the family.
        Text(family.name, style = Type.heading(32), modifier = Modifier.entrance(FreshItems.FAMILY, Entrance.STAMP))
        if (inviting) {
            // A server invitation works once: it is asked for when shown, and never stored.
            var attempt by remember { mutableIntStateOf(0) }
            val server = sharing.state.kind == Kind.SERVER
            var invite by remember { mutableStateOf<Result<String>?>(null) }
            if (server) {
                LaunchedEffect(attempt) {
                    invite = null
                    invite = runCatching { sharing.serverInvite() }.onFailure { if (it is CancellationException) throw it }
                }
            }
            val link = if (server) {
                invite?.getOrNull()
            } else {
                Invitation.https(
                family, drive = sharing.state.kind == Kind.DRIVE, iosClientId = sharing.state.iosClientId,
            )
            }
            var seen by rememberSaveable { mutableStateOf(false) }
            val appear = rememberPlay(remember { !seen }, Motion.CARD)
            LaunchedEffect(Unit) { seen = true }
            if (link != null) {
                QrCode(
                    link, stringResource(R.string.family_qr, family.name),
                    Modifier.entering(appear, Entrance.CARD).widthIn(max = 360.dp).fillMaxWidth(),
                )
                Text(stringResource(R.string.family_invite_help), style = Type.body, color = Theme.colors.muted)
                if (server) Text(stringResource(R.string.invite_server_help), style = Type.body, color = Theme.colors.muted)
                PrimaryButton(
                    stringResource(R.string.family_share),
                    onClick = { actions.share(link) },
                    icon = AppIcons.Share,
                    modifier = Modifier.fillMaxWidth(),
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
        } else {
            PrimaryButton(
                stringResource(R.string.family_invite),
                onClick = { inviting = true },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    Text(
        stringResource(if (family == null) R.string.family_join else R.string.family_join_other),
        style = Type.heading(20),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).semantics { heading() },
    )
    SecondaryButton(
        stringResource(R.string.family_scan), actions.scan,
        Modifier.fillMaxWidth(), icon = AppIcons.Camera,
    )
    SecondaryButton(stringResource(R.string.family_paste), { pasting = true }, Modifier.fillMaxWidth())
    if (pasting) {
        PasteDialog(
            onDone = {
                pasting = false
                actions.receive(it)
            },
            onDismiss = { pasting = false },
        )
    }
}

@Composable
private fun PasteDialog(onDone: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var link by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.paste_title)) },
        text = {
            Column {
                Field(
                    link, { link = it.take(4096) }, stringResource(R.string.paste_label),
                    keyboard = KeyboardType.Uri, capitalization = KeyboardCapitalization.None,
                )
                // The clipboard is only read when asked to.
                TextButton(
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        val copied = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                        link = copied?.coerceToText(context)?.toString()?.take(4096) ?: link
                    },
                ) { Text(stringResource(R.string.paste_from_clipboard)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(link) }, enabled = link.isNotBlank()) {
                Text(stringResource(R.string.next))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Question(
    family: Family?,
    invitation: String,
    hasTrips: Boolean,
    actions: FamilyActions,
    sharing: FamilySharing,
) {
    when (val result = Invitation.parse(invitation)) {
        is Invitation.Result.Rejected -> {
            Text(stringResource(R.string.invitation_bad_title), style = Type.heading(24))
            val reason = when (result.error) {
                Invitation.Error.NOT_INVITATION -> R.string.invitation_not_one
                Invitation.Error.VERSION -> R.string.invitation_version
                else -> R.string.invitation_damaged
            }
            Text(stringResource(reason), style = Type.body)
            PrimaryButton(stringResource(R.string.understood), actions.dismiss, Modifier.fillMaxWidth())
        }

        is Invitation.Result.Ok -> if (result.server != null) {
            val state = sharing.state
            if (state.kind == Kind.SERVER && state.server == result.server.url && result.family.id == family?.id &&
                state.problem != Problem.UNAUTHORIZED
            ) {
                Text(stringResource(R.string.join_server_already), style = Type.body)
                PrimaryButton(
                stringResource(R.string.understood),
                {
                    result.iosClientId?.let { sharing.keepIosClient(result.family.id, it) }
                    actions.dismiss()
                },
                Modifier.fillMaxWidth(),
            )
            } else {
                ServerJoin(result.family, result.server, sharing, onDone = actions.dismiss, onCancel = actions.dismiss)
            }
        } else if (result.family.id == family?.id) {
            Text(stringResource(R.string.join_already, family.name), style = Type.body)
            if (result.drive && sharing.state.kind != Kind.DRIVE) {
                Text(stringResource(R.string.join_drive), style = Type.body)
                SecondaryButton(
                    stringResource(R.string.drive_signin),
                    { actions.dismiss(); sharing.openDrive() },
                    Modifier.fillMaxWidth(),
                )
            }
            PrimaryButton(stringResource(R.string.understood), actions.dismiss, Modifier.fillMaxWidth())
        } else {
            Text(
                stringResource(R.string.join_question, result.family.name),
                style = Type.heading(24),
                modifier = Modifier.semantics { heading() },
            )
            if (family != null) Text(stringResource(R.string.join_current, family.name), style = Type.body)
            if (family != null || hasTrips) Text(stringResource(R.string.join_shared), style = Type.body)
            Text(stringResource(R.string.join_not_a_key), style = Type.body, color = Theme.colors.muted)
            if (sharing.state.kind == Kind.SERVER) {
                Text(stringResource(R.string.join_shared_server), style = Type.body)
            }
            if (result.drive) Text(stringResource(R.string.join_drive), style = Type.body)
            if (sharing.state.kind == Kind.LOCAL && !result.drive) {
                Text(stringResource(R.string.family_not_shared), style = Type.body, color = Theme.colors.muted)
            }
            PrimaryButton(
                stringResource(R.string.join_confirm),
                onClick = {
                    result.iosClientId?.let { sharing.keepIosClient(result.family.id, it) }
                    actions.join(result.family)
                    if (result.drive && sharing.state.kind != Kind.DRIVE) sharing.openDrive()
                },
                modifier = Modifier.fillMaxWidth(),
            )
            SecondaryButton(stringResource(R.string.cancel), actions.dismiss, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SectionTitle(title: Int) {
    Text(
        stringResource(title),
        style = Type.heading(24),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).semantics { heading() },
    )
}

/** Light, dark or as the phone is: a choice of this phone, never shared. */
@Composable
private fun Appearance(mode: ThemeMode, onMode: (ThemeMode) -> Unit) {
    PaperCard(R.string.appearance) {
        Chips(
            stringResource(R.string.theme), ThemeMode.entries,
            selected = { it == mode },
            text = {
                stringResource(
                    when (it) {
                        ThemeMode.AUTO -> R.string.theme_auto
                        ThemeMode.LIGHT -> R.string.theme_light
                        ThemeMode.DARK -> R.string.theme_dark
                    },
                )
            },
            onClick = onMode,
        )
    }
}

@Composable
private fun WhereTheDataIs(state: ConnectionState) {
    PaperCard(R.string.where_data) {
        if (state.kind == Kind.LOCAL) {
            Text(stringResource(R.string.data_only_here), style = Type.body)
        } else {
            Text(stringResource(R.string.data_here_and, connectionPlace(state)), style = Type.body)
            Text(connectionSummary(state), style = Type.hand(20), color = Theme.colors.muted)
        }
    }
}

@Composable
private fun About(version: String) {
    PaperCard(R.string.attributions) {
        Text(stringResource(R.string.map_attribution), style = Type.body)
        Text(stringResource(R.string.attribution_map_library), style = Type.body)
        Text(stringResource(R.string.attribution_fonts), style = Type.body)
    }
    Text(stringResource(R.string.app_version, version), style = Type.small, color = Theme.colors.muted)
}
