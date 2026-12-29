package com.cortins.carlostravels.ui.connection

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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Invitation
import com.cortins.carlostravels.data.connection.ConnectionState
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.connection.WizardProgress
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.ServerDevice
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.GroupKind
import com.cortins.carlostravels.domain.ServerAddress
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.ConfirmDialog
import com.cortins.carlostravels.ui.components.Field
import com.cortins.carlostravels.ui.components.IconAction
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.motion.Entrance
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.entering
import com.cortins.carlostravels.ui.motion.rememberPlay
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type

/** Where the person is inside Conexión. */
sealed interface Page {
    /** The state when connected, the three options when not. */
    data object Home : Page
    data object Choose : Page
    /** Said before leaving a place for another. */
    data class Change(val to: Kind) : Page
    data class Wizard(val progress: WizardProgress) : Page
    data object Done : Page
}

/** What is going on right now on the page. */
data class Busy(
    val working: Boolean = false,
    val problem: Problem? = null,
    /** "Probar conexión" found nothing wrong. */
    val tested: Boolean = false,
    /** Families found in the Drive that has just been signed into. */
    val families: List<Group>? = null,
    val devices: List<ServerDevice>? = null,
    val missingOriginals: Int = 0,
    val downloading: Pair<Int, Int>? = null,
    val failedDownloads: Int = 0,
)

/** What the Android side knows about this installation, for the Google steps. */
data class AppIdentity(val packageName: String, val sha1: String?)

class ConnectionActions(
    val close: () -> Unit = {},
    val go: (Page) -> Unit = {},
    val choose: (Kind) -> Unit = {},
    val sync: () -> Unit = {},
    val test: () -> Unit = {},
    val loadDevices: () -> Unit = {},
    val revoke: (ServerDevice) -> Unit = {},
    val stopSharing: () -> Unit = {},
    val downloadOriginals: () -> Unit = {},
    val open: (String) -> Unit = {},
    val copy: (String) -> Unit = {},
    val signIn: () -> Unit = {},
    val otherAccount: () -> Unit = {},
    val useFamily: (Group) -> Unit = {},
    val progress: () -> Unit = {},
    val saveIosClient: (String) -> Unit = {},
    val checkAddress: (String) -> Unit = {},
    val connect: (String, String) -> Unit = { _, _ -> },
)

object Links {
    const val PROJECT = "https://console.cloud.google.com/projectcreate"
    const val DRIVE_API = "https://console.cloud.google.com/apis/enableflow;apiid=drive.googleapis.com"
    const val BRANDING = "https://console.developers.google.com/auth/branding"
    const val AUDIENCE = "https://console.developers.google.com/auth/audience"
    const val CLIENTS = "https://console.developers.google.com/auth/clients"
    const val SERVER_GUIDE = "https://github.com/cortins-05/carlostravels/blob/main/docs/servidor.md"
}

private class GoogleStep(val title: Int, val text: Int, val open: Int? = null, val link: String? = null)

private val googleSteps = listOf(
    GoogleStep(R.string.drive_account_title, R.string.drive_account_text),
    GoogleStep(R.string.drive_project_title, R.string.drive_project_text, R.string.drive_project_open, Links.PROJECT),
    GoogleStep(R.string.drive_api_title, R.string.drive_api_text, R.string.drive_api_open, Links.DRIVE_API),
    GoogleStep(R.string.drive_consent_title, R.string.drive_consent_text, R.string.drive_consent_open, Links.BRANDING),
    GoogleStep(R.string.drive_publish_title, R.string.drive_publish_text, R.string.drive_publish_open, Links.AUDIENCE),
    GoogleStep(R.string.drive_client_title, R.string.drive_client_text, R.string.drive_client_open, Links.CLIENTS),
)

/** Step 0 is the question; then the preparation; the last one is signing in. */
val DRIVE_SIGN_IN_STEP = googleSteps.size + 1

private const val SERVER_STEPS = 3

@Composable
fun ConnectionScreen(
    state: ConnectionState,
    page: Page,
    busy: Busy,
    family: Group?,
    saved: WizardProgress?,
    identity: AppIdentity,
    actions: ConnectionActions,
) {
    val back: () -> Unit = {
        when {
            page is Page.Wizard && page.progress.step > 0 -> actions.go(
                Page.Wizard(
                    page.progress.copy(
                        // Who already had the project goes back from signing in to the question.
                        step = if (page.progress.haveProject && page.progress.kind == Kind.DRIVE) 0 else page.progress.step - 1,
                    ),
                ),
            )
            page is Page.Wizard || page is Page.Change -> actions.go(Page.Choose)
            page == Page.Choose && state.kind != Kind.LOCAL -> actions.go(Page.Home)
            else -> actions.close()
        }
    }
    BackHandler(onBack = back)
    Column(
        Modifier.fillMaxSize().background(Theme.colors.paper).windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconAction(AppIcons.Back, stringResource(R.string.connection_back), back)
            Text(
                stringResource(R.string.connection_title),
                style = Type.heading(26),
                modifier = Modifier.weight(1f).padding(start = 8.dp).semantics { heading() },
            )
            IconAction(AppIcons.Close, stringResource(R.string.close), actions.close)
        }
        // Each page scrolls from its top and comes in like a card.
        key(page) {
            val appear = rememberPlay(true, Motion.CARD)
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp).entering(appear, Entrance.CARD),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (page) {
                    Page.Home -> if (state.kind == Kind.LOCAL) Choose(state, saved, actions) else Status(state, busy, actions)
                    Page.Choose -> Choose(state, saved, actions)
                    is Page.Change -> Change(page.to, busy, actions)
                    is Page.Wizard -> when (page.progress.kind) {
                        Kind.SERVER -> ServerStep(page.progress, busy, actions)
                        else -> DriveStep(page.progress, busy, family, identity, actions)
                    }
                    Page.Done -> {
                        Title(R.string.done_title)
                        NotebookCard(color = Theme.colors.sun, tape = true, rotation = -1f) {
                            Text(stringResource(R.string.done_text), style = Type.hand(22), color = Theme.colors.onSun)
                        }
                        Text(connectionSummary(state), style = Type.bold)
                        PrimaryButton(stringResource(R.string.done_button), { actions.go(Page.Home) }, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun Title(text: Int) {
    Text(words(text), style = Type.heading(24), modifier = Modifier.semantics { heading() })
}

@Composable
private fun Trouble(busy: Busy) {
    if (busy.working) Text(stringResource(R.string.working), style = Type.hand(22), color = Theme.colors.muted)
    busy.problem?.let {
        NotebookCard(color = Theme.colors.sun) { Text(problemText(it), style = Type.bold, color = Theme.colors.onSun) }
    }
}

@Composable
private fun Choose(state: ConnectionState, saved: WizardProgress?, actions: ConnectionActions) {
    Title(R.string.connection_choose)
    if (saved != null) {
        SecondaryButton(
            stringResource(R.string.connection_resume), { actions.go(Page.Wizard(saved)) }, Modifier.fillMaxWidth(),
        )
    }
    val options = listOf(
        Triple(Kind.LOCAL, R.string.connection_local_title, R.string.connection_local_text),
        Triple(Kind.DRIVE, R.string.connection_drive_title, R.string.connection_drive_text),
        Triple(Kind.SERVER, R.string.connection_server_title, R.string.connection_server_text),
    )
    options.forEachIndexed { index, (kind, title, text) ->
        NotebookCard(tape = kind == state.kind, rotation = if (index % 2 == 0) -0.7f else 0.7f, onClick = { actions.choose(kind) }) {
            Text(stringResource(title), style = Type.heading(20), color = Theme.colors.tealAccent)
            Text(words(text), style = Type.body, color = Theme.colors.ink)
            if (kind == state.kind) {
                Text(stringResource(R.string.connection_current), style = Type.hand(20), color = Theme.colors.berryAccent)
            }
        }
    }
}

@Composable
private fun Status(state: ConnectionState, busy: Busy, actions: ConnectionActions) {
    var revoking by rememberSaveable { mutableStateOf<String?>(null) }
    NotebookCard(tape = true, rotation = -0.6f) {
        Text(connectionPlace(state), style = Type.bold, color = Theme.colors.tealAccent)
        Text(connectionSummary(state), style = Type.heading(22), color = Theme.colors.ink)
        connectionDetails(state).forEach { Text(it, style = Type.small, color = Theme.colors.muted) }
    }
    state.problem?.let {
        NotebookCard(color = Theme.colors.sun, rotation = 0.6f) { Text(problemText(it), style = Type.body, color = Theme.colors.onSun) }
    }
    if (state.needsUpdate) Text(words(R.string.status_update), style = Type.bold, color = Theme.colors.berryAccent)
    PrimaryButton(
        stringResource(R.string.sync_now), actions.sync, Modifier.fillMaxWidth(), enabled = !state.syncing,
    )
    if (state.problem == Problem.SIGN_IN_NEEDED || state.problem == Problem.OTHER_ACCOUNT) {
        SecondaryButton(stringResource(R.string.drive_signin), actions.signIn, Modifier.fillMaxWidth())
    }
    SecondaryButton(stringResource(R.string.sync_open), actions.progress, Modifier.fillMaxWidth())
    SecondaryButton(stringResource(R.string.test_connection), actions.test, Modifier.fillMaxWidth())
    Trouble(busy)
    if (busy.tested) Text(stringResource(R.string.test_ok), style = Type.hand(22), color = Theme.colors.tealAccent)

    if (state.kind == Kind.SERVER) {
        val devices = busy.devices
        if (devices == null) {
            SecondaryButton(stringResource(R.string.devices_load), actions.loadDevices, Modifier.fillMaxWidth())
        } else {
            NotebookCard {
                Text(words(R.string.devices_title), style = Type.heading(18))
                devices.forEach { device ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val name = when {
                            device.current -> stringResource(R.string.device_this, device.name)
                            device.revokedAt != null -> stringResource(R.string.device_revoked, device.name)
                            else -> device.name
                        }
                        Text(name, style = Type.body, modifier = Modifier.weight(1f))
                        if (!device.current && device.revokedAt == null) {
                            TextButton(onClick = { revoking = device.deviceId }) {
                                Text(stringResource(R.string.device_revoke), style = Type.bold, color = Theme.colors.berryAccent)
                            }
                        }
                    }
                }
            }
        }
        busy.devices?.firstOrNull { it.deviceId == revoking }?.let { device ->
            ConfirmDialog(
                stringResource(R.string.device_revoke_title, device.name), stringResource(R.string.device_revoke_text),
                stringResource(R.string.device_revoke), { revoking = null; actions.revoke(device) }, { revoking = null },
            )
        }
    }
    if (state.kind == Kind.DRIVE) InviteIphone(state.iosClientId, actions)
    SecondaryButton(stringResource(R.string.change_connection), { actions.go(Page.Choose) }, Modifier.fillMaxWidth())
}

/** Optional: the iOS client, so that invited iPhones need not type it. */
@Composable
private fun InviteIphone(saved: String?, actions: ConnectionActions) {
    var typed by rememberSaveable(saved) { mutableStateOf(saved.orEmpty()) }
    val value = typed.trim()
    NotebookCard {
        Text(stringResource(R.string.iphone_title), style = Type.heading(18), modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.iphone_text), style = Type.body)
        SecondaryButton(
            stringResource(R.string.drive_client_open), { actions.open(Links.CLIENTS) }, Modifier.fillMaxWidth(),
        )
        Field(
            typed, { typed = it.take(200) }, stringResource(R.string.iphone_client),
            capitalization = KeyboardCapitalization.None,
        )
        if (value == saved) {
            Text(stringResource(R.string.iphone_saved), style = Type.hand(20), color = Theme.colors.tealAccent)
        } else if (Invitation.isIosClientId(value)) {
            SecondaryButton(
                stringResource(R.string.iphone_save), { actions.saveIosClient(value) }, Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun Change(to: Kind, busy: Busy, actions: ConnectionActions) {
    Title(R.string.change_title)
    NotebookCard(tape = true) {
        Text(
            stringResource(if (to == Kind.LOCAL) R.string.stop_sharing_text else R.string.change_text),
            style = Type.body, color = Theme.colors.ink,
        )
    }
    if (busy.missingOriginals > 0) {
        NotebookCard(color = Theme.colors.sun, rotation = 0.6f) {
            Text(
                pluralStringResource(R.plurals.change_missing, busy.missingOriginals, busy.missingOriginals),
                style = Type.body, color = Theme.colors.onSun,
            )
        }
        val progress = busy.downloading
        if (progress != null) {
            Text(
                stringResource(R.string.change_downloading, progress.first, progress.second),
                style = Type.hand(22), color = Theme.colors.muted,
            )
        } else {
            PrimaryButton(stringResource(R.string.change_download), actions.downloadOriginals, Modifier.fillMaxWidth())
        }
    }
    if (busy.failedDownloads > 0) {
        Text(
            pluralStringResource(R.plurals.change_failed, busy.failedDownloads, busy.failedDownloads),
            style = Type.bold, color = Theme.colors.berryAccent,
        )
    }
    Trouble(busy)
    SecondaryButton(
        stringResource(if (to == Kind.LOCAL) R.string.stop_sharing else R.string.change_continue),
        {
            if (to == Kind.LOCAL) actions.stopSharing() else actions.go(Page.Wizard(WizardProgress(to, 0)))
        },
        Modifier.fillMaxWidth(),
    )
}

@Composable
private fun StepHeader(step: Int, total: Int, title: Int) {
    Text(stringResource(R.string.step_of, step, total), style = Type.hand(22), color = Theme.colors.berryAccent)
    Title(title)
}

@Composable
private fun DriveStep(
    progress: WizardProgress,
    busy: Busy,
    family: Group?,
    identity: AppIdentity,
    actions: ConnectionActions,
) {
    fun go(step: Int, haveProject: Boolean = progress.haveProject) =
        actions.go(Page.Wizard(progress.copy(step = step, haveProject = haveProject)))

    val step = progress.step.coerceIn(0, DRIVE_SIGN_IN_STEP)
    if (step == 0) {
        Title(R.string.drive_question)
        NotebookCard(color = Theme.colors.sun, tape = true, rotation = -1f) {
            Text(words(R.string.drive_question_note), style = Type.hand(22), color = Theme.colors.onSun)
        }
        PrimaryButton(
            stringResource(R.string.drive_question_yes), { go(DRIVE_SIGN_IN_STEP, true) }, Modifier.fillMaxWidth(),
        )
        SecondaryButton(stringResource(R.string.drive_question_no), { go(1, false) }, Modifier.fillMaxWidth())
        FriendsWarning()
        return
    }
    if (step == DRIVE_SIGN_IN_STEP) {
        SignIn(busy, family, actions)
        return
    }
    val current = googleSteps[step - 1]
    StepHeader(step, DRIVE_SIGN_IN_STEP, current.title)
    NotebookCard(tape = true, rotation = if (step % 2 == 0) 0.6f else -0.6f) {
        Text(words(current.text), style = Type.body, color = Theme.colors.ink)
    }
    if (current.link == Links.CLIENTS) {
        Copyable(R.string.drive_package, identity.packageName, actions)
        Copyable(R.string.drive_sha1, identity.sha1, actions)
    }
    if (current.link != null && current.open != null) {
        SecondaryButton(stringResource(current.open), { actions.open(current.link) }, Modifier.fillMaxWidth())
    }
    PrimaryButton(stringResource(R.string.step_done), { go(step + 1) }, Modifier.fillMaxWidth())
}

@Composable
private fun Copyable(label: Int, value: String?, actions: ConnectionActions) {
    NotebookCard {
        Text(stringResource(label), style = Type.small, color = Theme.colors.muted)
        Text(value ?: stringResource(R.string.drive_sha1_unknown), style = Type.bold, color = Theme.colors.ink)
        if (value != null) {
            SecondaryButton(stringResource(R.string.copy) + " · " + stringResource(label), { actions.copy(value) })
        }
    }
}

@Composable
private fun SignIn(busy: Busy, family: Group?, actions: ConnectionActions) {
    val found = busy.families
    if (found != null && found.isNotEmpty()) {
        Title(R.string.drive_pick_title)
        Text(stringResource(R.string.drive_pick_text), style = Type.body)
        found.forEach {
            PrimaryButton(stringResource(R.string.drive_pick_join, it.name), { actions.useFamily(it) }, Modifier.fillMaxWidth())
        }
        if (family != null && found.none { it.id == family.id }) {
            SecondaryButton(
                stringResource(R.string.drive_pick_own, family.name), { actions.useFamily(family) }, Modifier.fillMaxWidth(),
            )
        }
        Trouble(busy)
        SecondaryButton(stringResource(R.string.drive_other_account), actions.otherAccount, Modifier.fillMaxWidth())
        return
    }
    StepHeader(DRIVE_SIGN_IN_STEP, DRIVE_SIGN_IN_STEP, R.string.drive_signin_title)
    NotebookCard(tape = true, rotation = 0.6f) {
        Text(stringResource(R.string.drive_signin_text), style = Type.body, color = Theme.colors.ink)
    }
    FriendsWarning()
    Trouble(busy)
    PrimaryButton(
        stringResource(R.string.drive_signin), actions.signIn, Modifier.fillMaxWidth(), enabled = !busy.working,
    )
}

/** Friends share one Google account, so it is better one made for them. */
@Composable
private fun FriendsWarning() {
    if (LocalGroupKind.current != GroupKind.FRIENDS) return
    NotebookCard(color = Theme.colors.sun, rotation = 0.5f) {
        Text(stringResource(R.string.drive_friends_warning), style = Type.body, color = Theme.colors.onSun)
    }
}

@Composable
private fun ServerStep(progress: WizardProgress, busy: Busy, actions: ConnectionActions) {
    val step = progress.step.coerceIn(0, SERVER_STEPS - 1)
    val titles = listOf(R.string.server_intro_title, R.string.server_address_title, R.string.server_code_title)
    val texts = listOf(R.string.server_intro_text, R.string.server_address_text, R.string.server_code_text)
    StepHeader(step + 1, SERVER_STEPS, titles[step])
    NotebookCard(tape = true, rotation = if (step % 2 == 0) -0.6f else 0.6f) {
        Text(stringResource(texts[step]), style = Type.body, color = Theme.colors.ink)
    }
    when (step) {
        0 -> {
            SecondaryButton(
                stringResource(R.string.server_guide), { actions.open(Links.SERVER_GUIDE) }, Modifier.fillMaxWidth(),
            )
            PrimaryButton(
                stringResource(R.string.step_done), { actions.go(Page.Wizard(progress.copy(step = 1))) },
                Modifier.fillMaxWidth(),
            )
        }
        1 -> {
            var typed by rememberSaveable { mutableStateOf(ServerAddress.host(progress.address)) }
            val address = ServerAddress.normalise(typed)
            Field(
                typed, { typed = it.take(300) }, stringResource(R.string.server_address),
                error = if (typed.isNotBlank() && address == null) stringResource(R.string.server_address_bad) else null,
                keyboard = KeyboardType.Uri, capitalization = KeyboardCapitalization.None,
            )
            Trouble(busy)
            PrimaryButton(
                stringResource(R.string.server_check), { address?.let(actions.checkAddress) }, Modifier.fillMaxWidth(),
                enabled = address != null && !busy.working,
            )
        }
        else -> {
            // Never stored: it is a key while it lasts.
            var code by rememberSaveable { mutableStateOf("") }
            Text(ServerAddress.host(progress.address), style = Type.heading(20), color = Theme.colors.tealAccent)
            Field(
                code, { code = it.take(80) }, stringResource(R.string.server_code),
                keyboard = KeyboardType.Ascii, capitalization = KeyboardCapitalization.Characters,
            )
            Trouble(busy)
            PrimaryButton(
                stringResource(R.string.server_connect), { actions.connect(progress.address, code) },
                Modifier.fillMaxWidth(), enabled = code.isNotBlank() && !busy.working,
            )
        }
    }
}
