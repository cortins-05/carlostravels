package com.cortins.carlostravels.ui.connection

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.connection.ConnectionState
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.domain.Family
import com.cortins.carlostravels.domain.ServerAddress
import com.cortins.carlostravels.domain.ServerInvitation
import com.cortins.carlostravels.ui.components.Chips
import com.cortins.carlostravels.ui.components.PaperCard
import com.cortins.carlostravels.ui.components.PrimaryButton
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.theme.OnSun
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import kotlinx.coroutines.launch

/** A piece of paper stuck in the notebook: white or a yellow note, with its bit of tape. */
@Composable
fun NotebookCard(
    modifier: Modifier = Modifier,
    color: Color = Theme.colors.card,
    tape: Boolean = false,
    rotation: Float = 0f,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.fillMaxWidth().padding(top = if (tape) 9.dp else 0.dp).rotate(rotation)) {
        Column(
            Modifier.fillMaxWidth().shadow(4.dp, RectangleShape).background(color)
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = { if (color == Theme.colors.sun) OnSun { content() } else content() },
        )
        if (tape) {
            Box(
                Modifier.align(Alignment.TopCenter).offset(y = (-9).dp).rotate(-4f).size(64.dp, 19.dp)
                    .background(Theme.colors.sun.copy(alpha = 0.9f)),
            )
        }
    }
}

@Composable
fun problemText(problem: Problem): String = stringResource(
    when (problem) {
        Problem.NO_INTERNET -> R.string.problem_no_internet
        Problem.UNREACHABLE -> R.string.problem_unreachable
        Problem.BAD_ADDRESS -> R.string.problem_bad_address
        Problem.BAD_CERTIFICATE -> R.string.problem_certificate
        Problem.NOT_OUR_SERVER -> R.string.problem_not_server
        Problem.SERVER_ERROR -> R.string.problem_server_error
        Problem.RATE_LIMITED -> R.string.problem_rate
        Problem.WAITING_WIFI -> R.string.problem_wifi
        Problem.CLOCK -> R.string.problem_clock
        Problem.APP_TOO_OLD -> R.string.problem_app_old
        Problem.BAD_CODE -> R.string.problem_code
        Problem.BAD_REQUEST -> R.string.problem_request
        Problem.NEEDS_FAMILY -> R.string.problem_needs_family
        Problem.FAMILY_EXISTS -> R.string.problem_family_exists
        Problem.DEVICE_EXISTS -> R.string.problem_device_exists
        Problem.TOO_MANY_DEVICES -> R.string.problem_devices
        Problem.UNAUTHORIZED -> R.string.problem_unauthorized
        Problem.SIGN_IN_NEEDED -> R.string.problem_sign_in
        Problem.PERMISSION_DENIED -> R.string.problem_permission
        Problem.API_DISABLED -> R.string.problem_api
        Problem.GOOGLE_SETUP -> R.string.problem_google_setup
        Problem.GOOGLE_UNAVAILABLE -> R.string.problem_google
        Problem.NO_SPACE -> R.string.problem_space
        Problem.TOO_LARGE -> R.string.problem_too_large
        Problem.CONFLICT -> R.string.problem_conflict
        Problem.CORRUPT -> R.string.problem_corrupt
        Problem.PHONE_FULL -> R.string.problem_phone_full
        Problem.UNKNOWN -> R.string.problem_unknown
    },
)

/**
 * The state in a few calm words. "Todo subido" is only said when the mailbox has confirmed
 * everything this phone has.
 */
@Composable
fun connectionSummary(state: ConnectionState): String {
    if (state.kind == Kind.LOCAL) return stringResource(R.string.status_local)
    val pending = if (state.pending > 0) {
        pluralStringResource(R.plurals.status_pending, state.pending, state.pending)
    } else {
        null
    }
    val head = when {
        !state.online -> stringResource(R.string.status_offline)
        state.syncing -> stringResource(R.string.status_syncing)
        state.problem != null && !state.problem.temporary -> stringResource(R.string.status_attention)
        pending != null && state.wifiOnly && state.problem == null -> null
        pending == null && state.lastSync != null && state.problem == null -> stringResource(R.string.status_up_to_date)
        else -> null
    }
    return when {
        head != null && pending != null -> stringResource(R.string.status_with, head, pending)
        else -> head ?: pending ?: stringResource(R.string.status_never)
    }
}

@Composable
fun connectionPlace(state: ConnectionState): String = when (state.kind) {
    Kind.LOCAL -> stringResource(R.string.connection_local_title)
    Kind.DRIVE -> state.account?.let { stringResource(R.string.connection_via_drive_account, it) }
        ?: stringResource(R.string.connection_via_drive)
    Kind.SERVER -> stringResource(R.string.connection_via_server, ServerAddress.host(state.server.orEmpty()))
}

@Composable
fun connectionDetails(state: ConnectionState): List<String> {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    return listOfNotNull(
        state.lastSync?.let {
            stringResource(
                R.string.status_last,
                DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS),
            )
        } ?: stringResource(R.string.status_never),
        state.used?.let { used ->
            state.quota?.let { stringResource(R.string.status_space_quota, size(used), size(it)) }
                ?: stringResource(R.string.status_space, size(used))
        },
    )
}

/** The Conexión card of "Nuestra familia". */
@Composable
fun ConnectionEntry(state: ConnectionState, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    PaperCard(R.string.connection_title, modifier) {
        if (state.kind == Kind.LOCAL) {
            Text(stringResource(R.string.connection_entry_local), style = Type.body)
        } else {
            Text(connectionPlace(state), style = Type.body)
            Text(connectionSummary(state), style = Type.hand(20), color = Theme.colors.muted)
        }
        SecondaryButton(stringResource(R.string.connection_open), onOpen, Modifier.fillMaxWidth())
    }
}

/** For "En este móvil": whether originals may travel on mobile data. */
@Composable
fun OriginalsSetting(wifiOnly: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    PaperCard(R.string.originals_title, modifier) {
        Chips(
            stringResource(R.string.originals_label),
            listOf(true, false),
            selected = { it == wifiOnly },
            text = { stringResource(if (it) R.string.originals_wifi else R.string.originals_any) },
            onClick = onChange,
        )
    }
}

/** What "Mi familia" needs to know about where the trips are shared. */
class FamilySharing(
    val state: ConnectionState = ConnectionState(),
    /** A fresh single use link to the family server. Fails when the server cannot be reached. */
    val serverInvite: suspend () -> String = { error("No server") },
    /** Pairs with the server of an invitation; null when it worked. */
    val joinServer: suspend (Family, ServerInvitation) -> Problem? = { _, _ -> null },
    /** Keeps the iOS client that an invitation brought. */
    val keepIosClient: (familyId: String, clientId: String) -> Unit = { _, _ -> },
    /** Opens the Google sign-in for a family that shares through Drive. */
    val openDrive: () -> Unit = {},
    /** The entry to Conexión. */
    val entry: @Composable () -> Unit = {},
    /** This phone's own settings about sharing. */
    val phone: @Composable () -> Unit = {},
)

/**
 * Before anything is sent to a server named by a link: its host, large, and a clear question. A
 * hostile link could otherwise make the phone copy everything elsewhere.
 */
@Composable
fun ServerJoin(
    family: Family,
    server: ServerInvitation,
    sharing: FamilySharing,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    Text(
        stringResource(R.string.join_question, family.name),
        style = Type.heading(24),
        modifier = Modifier.semantics { heading() },
    )
    Text(stringResource(R.string.join_server_question), style = Type.bold)
    NotebookCard(color = Theme.colors.sun, tape = true, rotation = -1f) {
        Text(ServerAddress.host(server.url), style = Type.heading(26), color = Theme.colors.onSun)
    }
    Text(stringResource(R.string.join_server_warning), style = Type.body)
    if (sharing.state.kind != Kind.LOCAL && sharing.state.server != server.url) {
        Text(stringResource(R.string.join_server_change, connectionPlace(sharing.state)), style = Type.body)
    }
    if (working) Text(stringResource(R.string.working), style = Type.hand(22), color = Theme.colors.muted)
    problem?.let { Text(problemText(it), style = Type.bold, color = Theme.colors.berryAccent) }
    PrimaryButton(
        stringResource(R.string.join_server_confirm),
        onClick = {
            working = true
            problem = null
            scope.launch {
                problem = sharing.joinServer(family, server)
                working = false
                if (problem == null) onDone()
            }
        },
        modifier = Modifier.fillMaxWidth(),
        enabled = !working,
    )
    SecondaryButton(stringResource(R.string.cancel), onCancel, Modifier.fillMaxWidth())
}
