package com.cortins.carlostravels.ui.connection

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cortins.carlostravels.AppContainer
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.connection.WizardProgress
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

/** The SHA-1 of the certificate this installed app is signed with, as Google's console wants it. */
fun appIdentity(context: Context): AppIdentity {
    val signature = runCatching {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            .signingInfo?.apkContentsSigners?.firstOrNull()
    }.getOrNull()
    val sha1 = signature?.let { certificate ->
        MessageDigest.getInstance("SHA-1").digest(certificate.toByteArray()).joinToString(":") { "%02X".format(it) }
    }
    return AppIdentity(context.packageName, sha1)
}

private fun WizardProgress.encoded() = "${kind.name}|$step|$haveProject|$address"

private fun decodePage(text: String): Page {
    val parts = text.split('|')
    return when (parts[0]) {
        "choose" -> Page.Choose
        "done" -> Page.Done
        "change" -> Page.Change(Kind.valueOf(parts[1]))
        "home" -> Page.Home
        else -> Page.Wizard(
            WizardProgress(Kind.valueOf(parts[0]), parts[1].toInt(), parts.drop(3).joinToString("|"), parts[2].toBoolean()),
        )
    }
}

private fun Page.encoded(): String = when (this) {
    Page.Home -> "home"
    Page.Choose -> "choose"
    Page.Done -> "done"
    is Page.Change -> "change|${to.name}"
    is Page.Wizard -> progress.encoded()
}

/** The whole of Conexión, for one group. Anything that can open it needs only this. */
@Composable
fun ConnectionRoute(
    container: AppContainer,
    groupId: String,
    onClose: () -> Unit,
    resume: Boolean = false,
    onProgress: () -> Unit = {},
    /** What was connected turned out to be another group: its id. */
    onOther: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val groups by container.settings.groups.collectAsStateWithLifecycle()
    // Left from another screen: there is nothing to connect.
    val family = groups.firstOrNull { it.id == groupId } ?: return
    val connection = container.connections.of(groupId)
    val store = connection.store
    val state by connection.state.collectAsStateWithLifecycle()
    var encoded by rememberSaveable {
        mutableStateOf(store.wizard?.takeIf { resume }?.let { Page.Wizard(it).encoded() } ?: "home")
    }
    var busy by remember { mutableStateOf(Busy()) }
    val page = decodePage(encoded)
    val identity = remember { appIdentity(context) }

    LaunchedEffect(Unit) { connection.refresh() }

    fun go(next: Page) {
        // Kept, so that leaving for the browser or closing the app does not lose the way.
        if (next is Page.Wizard) store.wizard = next.progress
        busy = Busy()
        encoded = next.encoded()
    }

    fun attempt(block: suspend () -> Unit) {
        busy = busy.copy(working = true, problem = null, tested = false)
        scope.launch {
            busy = try {
                block()
                busy.copy(working = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                busy.copy(working = false, problem = connection.problemOf(e), downloading = null)
            }
        }
    }

    suspend fun connected(id: String) {
        if (id == groupId) go(Page.Done) else onOther(id)
        container.connections.of(id).sync()
    }

    suspend fun signedIn() {
        // Those this phone is already in have their own page.
        val found = connection.driveFamilies().filter { it.id == groupId || groups.none { own -> own.id == it.id } }
        // Nothing there yet, or ours: nothing to ask.
        if (found.isEmpty() || found.any { it.id == groupId }) {
            connection.connectDrive(family)
            connected(groupId)
        } else {
            busy = busy.copy(families = found)
        }
    }

    /** Renewing a permission only syncs again; the first time there is also a family to settle. */
    suspend fun agreed() {
        if (state.kind == Kind.DRIVE && page == Page.Home) {
            connection.renew()
            connection.sync()
        } else {
            signedIn()
        }
    }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        attempt {
            connection.offer(container.googleAuth.consented(result.data))
            agreed()
        }
    }

    CompositionLocalProvider(LocalGroupKind provides family.kind, LocalGroupAccount provides state.account) {
    ConnectionScreen(
        state, page, busy, family,
        saved = store.wizard,
        identity = identity,
        actions = ConnectionActions(
            close = onClose,
            progress = onProgress,
            saveIosClient = connection::keepIosClientId,
            go = ::go,
            choose = { kind ->
                when {
                    kind == state.kind -> if (kind == Kind.LOCAL) onClose() else go(Page.Home)
                    state.kind == Kind.LOCAL -> go(Page.Wizard(WizardProgress(kind, 0)))
                    else -> {
                        go(Page.Change(kind))
                        scope.launch { busy = busy.copy(missingOriginals = connection.missingOriginals().size) }
                    }
                }
            },
            sync = { scope.launch { connection.sync() } },
            test = {
                attempt {
                    val problem = connection.test()
                    busy = busy.copy(problem = problem, tested = problem == null)
                }
            },
            loadDevices = { attempt { busy = busy.copy(devices = connection.devices()) } },
            revoke = { device ->
                attempt {
                    connection.revoke(device.deviceId)
                    busy = busy.copy(devices = connection.devices())
                }
            },
            stopSharing = {
                attempt {
                    connection.disconnect()
                    go(Page.Choose)
                }
            },
            downloadOriginals = {
                attempt {
                    val failed = connection.downloadOriginals { done, total ->
                        busy = busy.copy(downloading = done to total)
                    }
                    busy = busy.copy(
                        downloading = null, failedDownloads = failed, missingOriginals = connection.missingOriginals().size,
                    )
                }
            },
            open = { link ->
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link.toUri())) }
            },
            copy = { value ->
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("Carlos Travels", value))
                Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
            },
            signIn = {
                attempt {
                    // A connected group only renews its own account.
                    val signIn = container.googleAuth.signIn(state.account.takeIf { state.kind == Kind.DRIVE })
                    val screen = signIn.screen
                    if (screen != null) {
                        consent.launch(IntentSenderRequest.Builder(screen.intentSender).build())
                    } else {
                        connection.offer(signIn.tokens)
                        agreed()
                    }
                }
            },
            otherAccount = {
                // The account chooser appears again at the next sign-in.
                connection.offer(null)
                busy = Busy()
            },
            useFamily = { chosen ->
                attempt {
                    connection.connectDrive(chosen)
                    connected(chosen.id)
                }
            },
            checkAddress = { address ->
                attempt {
                    connection.probe(address)
                    go(Page.Wizard(WizardProgress(Kind.SERVER, 2, address)))
                }
            },
            connect = { address, code ->
                attempt {
                    connected(connection.connectServer(address, code).id)
                }
            },
        ),
    )
    }
}
