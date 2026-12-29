package com.cortins.carlostravels.ui.groups

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.Profile
import com.cortins.carlostravels.data.ThemeMode
import com.cortins.carlostravels.data.connection.ConnectionState
import com.cortins.carlostravels.data.connection.GroupStatus
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.GroupKind
import com.cortins.carlostravels.domain.Invitation
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.Chips
import com.cortins.carlostravels.ui.components.Field
import com.cortins.carlostravels.ui.components.IconAction
import com.cortins.carlostravels.ui.components.PaperCard
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.connection.GroupSharing
import com.cortins.carlostravels.ui.connection.LocalGroupKind
import com.cortins.carlostravels.ui.connection.NotebookCard
import com.cortins.carlostravels.ui.connection.ServerJoin
import com.cortins.carlostravels.ui.connection.connectionPlace
import com.cortins.carlostravels.ui.connection.connectionSummary
import com.cortins.carlostravels.ui.connection.words
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

class GroupsActions(
    val create: (Group) -> Unit = {},
    val join: (Group) -> Unit = {},
    /** A link to be checked and confirmed. */
    val receive: (String) -> Unit = {},
    val dismiss: () -> Unit = {},
    val scan: () -> Unit = {},
    val open: (groupId: String) -> Unit = {},
    val profile: () -> Unit = {},
    val close: () -> Unit = {},
)

/** A screen of the notebook with its title and a way out. */
@Composable
internal fun Sheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Theme.colors.paper)
            .windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(AppIcons.Close, stringResource(R.string.close), onClose)
            Text(title, style = Type.heading(26), modifier = Modifier.padding(start = 8.dp).semantics { heading() })
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

/**
 * "Grupos". While there is an [invitation] it shows only the question about it: nobody joins
 * a group without seeing its name and saying yes.
 */
@Composable
fun GroupsScreen(
    groups: List<GroupStatus>,
    invitation: String?,
    actions: GroupsActions,
    profile: Profile? = null,
    /** Right after the name, at first use: there is a way to go on without a group. */
    firstRun: Boolean = false,
    themeMode: ThemeMode = ThemeMode.AUTO,
    onThemeMode: (ThemeMode) -> Unit = {},
    version: String = "",
    sharing: GroupSharing = GroupSharing(),
) {
    BackHandler(onBack = if (invitation != null) actions.dismiss else actions.close)
    Sheet(stringResource(R.string.groups_title), actions.close) {
        if (invitation != null) {
            Question(groups, invitation, actions, sharing)
            return@Sheet
        }
        if (groups.isEmpty()) {
            Text(stringResource(R.string.groups_intro), style = Type.body, color = Theme.colors.muted)
        }
        groups.forEachIndexed { index, status -> GroupCard(status, index) { actions.open(status.group.id) } }
        CreateGroup(actions.create)
        Join(actions)
        SectionTitle(R.string.section_phone)
        if (profile != null) {
            SecondaryButton(
                profile.name + " · " + stringResource(R.string.profile), actions.profile,
                Modifier.fillMaxWidth(), icon = AppIcons.Person,
            )
        }
        Appearance(themeMode, onThemeMode)
        WhereTheDataIs(groups.any { it.state.kind != Kind.LOCAL })
        About(version)
        if (firstRun && groups.isEmpty()) {
            TextButton(onClick = actions.close) {
                Text(stringResource(R.string.family_later), style = Type.bold)
            }
        }
    }
}

@Composable
private fun GroupCard(status: GroupStatus, index: Int, onOpen: () -> Unit) {
    NotebookCard(tape = true, rotation = if (index % 2 == 0) -0.6f else 0.6f, onClick = onOpen) {
        Text(status.group.name, style = Type.heading(24), color = Theme.colors.ink)
        Text(kindName(status.group.kind), style = Type.hand(20), color = Theme.colors.berryAccent)
        Text(connectionPlace(status.state), style = Type.body, color = Theme.colors.ink)
        if (status.state.kind != Kind.LOCAL) {
            Text(connectionSummary(status.state), style = Type.small, color = Theme.colors.muted)
        }
    }
}

@Composable
internal fun kindName(kind: GroupKind) =
    stringResource(if (kind == GroupKind.FRIENDS) R.string.group_friends else R.string.group_family)

/** The kind and the name, to make a group or to change one. */
@Composable
internal fun NameAndKind(name: String, kind: GroupKind, onName: (String) -> Unit, onKind: (GroupKind) -> Unit) {
    Chips(
        stringResource(R.string.group_kind), GroupKind.entries,
        selected = { it == kind }, text = { kindName(it) }, onClick = onKind,
    )
    Field(
        name,
        { if (it.codePointCount(0, it.length) <= Invitation.MAX_NAME_POINTS) onName(it) },
        stringResource(if (kind == GroupKind.FRIENDS) R.string.group_name_friends else R.string.group_name_family),
        capitalization = KeyboardCapitalization.Words,
    )
}

@Composable
private fun CreateGroup(onCreate: (Group) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(GroupKind.FAMILY) }
    if (!open) {
        PrimaryButton(
            stringResource(R.string.group_create), { open = true }, Modifier.fillMaxWidth(), icon = AppIcons.Plus,
        )
        return
    }
    NotebookCard {
        NameAndKind(name, kind, { name = it }, { kind = it })
        PrimaryButton(
            stringResource(R.string.group_create_confirm),
            onClick = {
                onCreate(Group(newId(), name.trim(), kind))
                open = false
                name = ""
            },
            enabled = Invitation.isValidName(name.trim()),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Join(actions: GroupsActions) {
    var pasting by rememberSaveable { mutableStateOf(false) }
    Text(
        stringResource(R.string.group_join),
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
private fun Question(groups: List<GroupStatus>, invitation: String, actions: GroupsActions, sharing: GroupSharing) {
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

        is Invitation.Result.Ok -> CompositionLocalProvider(LocalGroupKind provides result.family.kind) {
            Invited(groups, result, actions, sharing)
        }
    }
}

/** Accepting adds a group: it never replaces one nor moves a trip. */
@Composable
private fun Invited(
    groups: List<GroupStatus>,
    result: Invitation.Result.Ok,
    actions: GroupsActions,
    sharing: GroupSharing,
) {
    val own = groups.firstOrNull { it.group.id == result.family.id }
    val server = result.server
    fun keep() {
        result.iosClientId?.let(sharing.keepIosClient)
    }
    if (server != null) {
        val state = own?.state
        if (state != null && state.kind == Kind.SERVER && state.server == server.url &&
            state.problem != Problem.UNAUTHORIZED
        ) {
            Text(stringResource(R.string.join_server_already), style = Type.body)
            PrimaryButton(stringResource(R.string.understood), actions.dismiss, Modifier.fillMaxWidth())
        } else {
            ServerJoin(
                result.family, server, state ?: ConnectionState(), sharing,
                onDone = { actions.dismiss(); actions.open(result.family.id) },
                onCancel = actions.dismiss,
            )
        }
    } else if (own != null) {
        Text(words(R.string.join_already, own.group.name), style = Type.body)
        if (result.drive && own.state.kind != Kind.DRIVE) {
            Text(words(R.string.join_drive), style = Type.body)
            SecondaryButton(
                stringResource(R.string.drive_signin),
                { keep(); actions.dismiss(); sharing.openDrive(own.group.id) },
                Modifier.fillMaxWidth(),
            )
        }
        PrimaryButton(stringResource(R.string.understood), { keep(); actions.dismiss() }, Modifier.fillMaxWidth())
    } else {
        Text(
            words(R.string.join_question, result.family.name),
            style = Type.heading(24),
            modifier = Modifier.semantics { heading() },
        )
        if (groups.isNotEmpty()) Text(stringResource(R.string.join_adds), style = Type.body)
        Text(words(R.string.join_not_a_key), style = Type.body, color = Theme.colors.muted)
        if (result.drive) {
            Text(words(R.string.join_drive), style = Type.body)
        } else {
            Text(stringResource(R.string.family_not_shared), style = Type.body, color = Theme.colors.muted)
        }
        PrimaryButton(
            stringResource(R.string.join_confirm),
            onClick = {
                keep()
                actions.join(result.family)
                if (result.drive) sharing.openDrive(result.family.id)
            },
            modifier = Modifier.fillMaxWidth(),
        )
        SecondaryButton(stringResource(R.string.cancel), actions.dismiss, Modifier.fillMaxWidth())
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
internal fun SectionTitle(title: Int) {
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
private fun WhereTheDataIs(shared: Boolean) {
    PaperCard(R.string.where_data) {
        Text(stringResource(if (shared) R.string.data_groups else R.string.data_only_here), style = Type.body)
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
