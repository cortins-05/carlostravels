package com.cortins.carlostravels.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.cortins.carlostravels.AppContainer
import com.cortins.carlostravels.R
import com.cortins.carlostravels.UiEvent
import com.cortins.carlostravels.data.UnsavedTicket
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.connection.WizardProgress
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.Family
import com.cortins.carlostravels.ui.components.CachingMediaSource
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.connection.ConnectionEntry
import com.cortins.carlostravels.ui.connection.ConnectionRoute
import com.cortins.carlostravels.ui.connection.DRIVE_SIGN_IN_STEP
import com.cortins.carlostravels.ui.connection.FamilySharing
import com.cortins.carlostravels.ui.connection.LocalSyncNotice
import com.cortins.carlostravels.ui.connection.OriginalsSetting
import com.cortins.carlostravels.ui.connection.SyncNotice
import com.cortins.carlostravels.ui.connection.SyncScreen
import com.cortins.carlostravels.ui.connection.noticeText
import com.cortins.carlostravels.ui.connection.connectionPlace
import com.cortins.carlostravels.ui.connection.connectionSummary
import com.cortins.carlostravels.ui.family.FamilyActions
import com.cortins.carlostravels.ui.family.FamilyScreen
import com.cortins.carlostravels.ui.map.LocalCurrentLocation
import com.cortins.carlostravels.ui.map.LocalMapRenderer
import com.cortins.carlostravels.ui.map.MapLibreRenderer
import com.cortins.carlostravels.ui.map.PhoneLocation
import com.cortins.carlostravels.ui.motion.FreshItems
import com.cortins.carlostravels.ui.motion.LocalFresh
import com.cortins.carlostravels.ui.motion.LocalReducedMotion
import com.cortins.carlostravels.ui.motion.systemReducedMotion
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.cortins.carlostravels.ui.theme.WindowTheme
import com.cortins.carlostravels.ui.theme.applyNightMode
import com.cortins.carlostravels.ui.trip.TripRoute
import com.cortins.carlostravels.ui.trips.MemberDraft
import com.cortins.carlostravels.ui.trips.OnboardingScreen
import com.cortins.carlostravels.ui.trips.TripDraft
import com.cortins.carlostravels.ui.trips.TripFormScreen
import com.cortins.carlostravels.ui.trips.TripListScreen
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

private object Routes {
    const val TRIPS = "trips"
    const val NEW_TRIP = "new-trip"
    const val PROFILE = "profile"
    const val FAMILY = "family"
    const val SYNC = "sync"
    const val CONNECTION = "connection"
    const val TRIP = "trip/{tripId}"
    fun trip(id: String) = "trip/$id"
}

@Composable
fun AppRoot(container: AppContainer) {
    val media = remember { CachingMediaSource(container.images::thumbnail, container.images::file) }
    val map = remember { MapLibreRenderer(container.images::thumbnail) }
    val themeMode by container.settings.themeMode.collectAsStateWithLifecycle()
    val dark = themeMode.isDark(isSystemInDarkTheme())
    val context = LocalContext.current
    val location = remember { PhoneLocation(context.applicationContext) }
    LaunchedEffect(themeMode) { applyNightMode(context, themeMode) }
    CarlosTravelsTheme(dark) {
        WindowTheme(dark)
        CompositionLocalProvider(
            LocalMedia provides media,
            LocalMapRenderer provides map,
            LocalCurrentLocation provides location,
            LocalFresh provides container.fresh,
            LocalReducedMotion provides systemReducedMotion(),
        ) {
            val damaged by container.settings.databaseDamaged.collectAsStateWithLifecycle()
            if (damaged) DamagedDataDialog { container.settings.setDatabaseDamaged(false) }
            val profile by container.settings.profile.collectAsStateWithLifecycle()
            var offerFamily by rememberSaveable { mutableStateOf(false) }
            if (profile == null) {
                OnboardingScreen(
                    null,
                    onDone = {
                        offerFamily = true
                        container.settings.saveProfile(it)
                    },
                )
            } else {
                Navigation(container, offerFamily) { offerFamily = false }
            }
        }
    }
}

@Composable
private fun Navigation(container: AppContainer, offerFamily: Boolean, onFamilyOffered: () -> Unit) {
    val navigation = rememberNavController()
    val snackbars = remember { SnackbarHostState() }
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var receiptToOpen by rememberSaveable { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(container) {
        container.events.receiveAsFlow().collect { event ->
            when (event) {
                is UiEvent.Message -> scope.launch {
                    snackbars.showSnackbar(resources.getString(event.text, *event.args.toTypedArray()))
                }
                is UiEvent.PhotosFailed -> scope.launch {
                    snackbars.showSnackbar(
                        resources.getQuantityString(R.plurals.import_failed, event.count, event.count),
                    )
                }
                // The keepsake may be ready after the person has left the app, and the system does
                // not let an app out of sight open anything: the sheet waits for their return.
                is UiEvent.Share -> scope.launch { lifecycle.withResumed { share(context, event.file) } }
                is UiEvent.OpenReceipt -> receiptToOpen = event.receiptId
            }
        }
    }

    val invitation by container.invitation.collectAsStateWithLifecycle()
    // After the graph exists: the first run offers the family, and an invitation always opens it.
    val current = navigation.currentBackStackEntryAsState().value?.destination?.route
    LaunchedEffect(current, offerFamily, invitation) {
        if (current != null && (offerFamily || invitation != null)) {
            if (current != Routes.FAMILY) navigation.navigate(Routes.FAMILY) { launchSingleTop = true }
            if (offerFamily) onFamilyOffered()
        }
    }

    // Closing twice (a double tap during the exit animation) must not pop the screen underneath.
    fun close(entry: NavBackStackEntry) {
        if (navigation.currentBackStackEntry?.id == entry.id) navigation.popBackStack()
    }
    fun open(route: String) = navigation.navigate(route) { launchSingleTop = true }

    val unsaved by container.unsavedTickets.collectAsStateWithLifecycle()
    unsaved.firstOrNull()?.let { ticket -> UnsavedTicketDialog(container, ticket) }

    Box(Modifier.fillMaxSize()) {
        NavHost(navigation, startDestination = Routes.TRIPS) {
            composable(Routes.TRIPS) {
                val trips by remember { container.repository.trips() }.collectAsStateWithLifecycle(emptyList())
                val family by container.settings.family.collectAsStateWithLifecycle()
                val connection by container.connection.state.collectAsStateWithLifecycle()
                val progress by container.connection.progress.collectAsStateWithLifecycle()
                val notice = noticeText(connection, progress)
                TripListScreen(
                    trips,
                    sharing = notice ?: if (connection.kind == Kind.LOCAL) {
                        null
                    } else {
                        connectionPlace(connection) + " · " + connectionSummary(connection)
                    },
                    onSharing = if (notice != null) ({ open(Routes.SYNC) }) else null,
                    familyName = family?.name,
                    onFamily = { open(Routes.FAMILY) },
                    onOpen = { open(Routes.trip(it)) },
                    onNew = { open(Routes.NEW_TRIP) },
                    onProfile = { open(Routes.PROFILE) },
                )
            }
            composable(
                Routes.CONNECTION + "?resume={resume}",
                arguments = listOf(navArgument("resume") { defaultValue = "false" }),
            ) { entry ->
                ConnectionRoute(
                    container, { close(entry) }, entry.arguments?.getString("resume") == "true",
                    onProgress = { open(Routes.SYNC) },
                )
            }
            composable(Routes.SYNC) { entry ->
                val connection by container.connection.state.collectAsStateWithLifecycle()
                val progress by container.connection.progress.collectAsStateWithLifecycle()
                val scope = rememberCoroutineScope()
                LaunchedEffect(Unit) { container.connection.refresh() }
                SyncScreen(connection, progress, { scope.launch { container.connection.sync() } }, { close(entry) })
            }
            composable(Routes.FAMILY) { entry ->
                val family by container.settings.family.collectAsStateWithLifecycle()
                val trips by remember { container.repository.trips() }.collectAsStateWithLifecycle(emptyList())
                val connection by container.connection.state.collectAsStateWithLifecycle()
                LaunchedEffect(Unit) { container.connection.refresh() }
                val themeMode by container.settings.themeMode.collectAsStateWithLifecycle()
                FamilyScreen(
                    sharing = FamilySharing(
                        state = connection,
                        serverInvite = { container.connection.invite().first },
                        joinServer = { family, server -> container.joinServer(family, server) },
                        keepIosClient = container.connection::keepIosClientId,
                        openDrive = {
                            container.connectionStore.wizard = WizardProgress(Kind.DRIVE, DRIVE_SIGN_IN_STEP, haveProject = true)
                            navigation.navigate(Routes.CONNECTION + "?resume=true")
                        },
                        entry = { ConnectionEntry(connection, { open(Routes.CONNECTION) }) },
                        phone = { OriginalsSetting(connection.wifiOnly, container.connection::setWifiOnly) },
                    ),
                    themeMode = themeMode,
                    onThemeMode = container.settings::setThemeMode,
                    version = remember {
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
                    },
                    family = family,
                    invitation = invitation,
                    hasTrips = trips.isNotEmpty(),
                    actions = FamilyActions(
                        create = {
                            container.fresh.add(FreshItems.FAMILY)
                            container.settings.saveFamily(Family(newId(), it))
                        },
                        join = {
                            container.fresh.add(FreshItems.FAMILY)
                            container.settings.saveFamily(it)
                            container.dismissInvitation()
                        },
                        receive = container::receiveInvitation,
                        dismiss = container::dismissInvitation,
                        scan = {
                            scanInvitation(context, container::receiveInvitation) {
                                scope.launch { snackbars.showSnackbar(resources.getString(R.string.scan_failed)) }
                            }
                        },
                        share = { shareText(context, it) },
                        close = {
                            container.dismissInvitation()
                            close(entry)
                        },
                    ),
                )
            }
            composable(Routes.PROFILE) { entry ->
                val myProfile by container.settings.profile.collectAsStateWithLifecycle()
                OnboardingScreen(
                    myProfile,
                    onDone = { container.settings.saveProfile(it); close(entry) },
                    onClose = { close(entry) },
                )
            }
            composable(Routes.NEW_TRIP) { entry ->
                val myProfile by container.settings.profile.collectAsStateWithLifecycle()
                val me = myProfile ?: return@composable
                val today = LocalDate.now()
                var saving by remember { mutableStateOf(false) }
                val formId = rememberSaveable { newId() }
                TripFormScreen(
                    initial = TripDraft(
                        "", today.toString(), today.plusDays(3).toString(), "EUR",
                        listOf(MemberDraft(null, me.name, me.color, isMe = true)),
                    ),
                    editing = false,
                    currencyLocked = false,
                    onSave = { draft ->
                        // A second tap must not create a second trip.
                        if (!saving) {
                            saving = true
                            scope.launch {
                                var id: String? = null
                                container.trySave { id = container.saveTrip(null, draft, formId) }
                                saving = false
                                val created = id ?: return@launch
                                if (navigation.currentBackStackEntry?.id == entry.id) {
                                    navigation.popBackStack()
                                    open(Routes.trip(created))
                                }
                            }
                        }
                    },
                    onDelete = null,
                    onClose = { close(entry) },
                )
            }
            composable(Routes.TRIP) { entry ->
                val tripId = entry.arguments?.getString("tripId") ?: return@composable
                val notice: @Composable () -> Unit = {
                    val connection by container.connection.state.collectAsStateWithLifecycle()
                    val progress by container.connection.progress.collectAsStateWithLifecycle()
                    noticeText(connection, progress)?.let { SyncNotice(it) { open(Routes.SYNC) } }
                }
                CompositionLocalProvider(LocalSyncNotice provides notice) {
                    TripRoute(
                        container, tripId,
                        receiptToOpen = receiptToOpen,
                        onReceiptOpened = { receiptToOpen = null },
                        onLeave = { navigation.popBackStack(Routes.TRIPS, inclusive = false) },
                    )
                }
            }
        }
        SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))
    }
}

/** Losing what was stored is never silent: the damaged file is kept, and the person is told. */
@Composable
private fun DamagedDataDialog(onRead: () -> Unit) {
    AlertDialog(
        // Only the button closes it: it must be read.
        onDismissRequest = {},
        title = { Text(stringResource(R.string.damaged_title)) },
        text = { Text(stringResource(R.string.damaged_text)) },
        confirmButton = { TextButton(onClick = onRead) { Text(stringResource(R.string.understood)) } },
    )
}

/** A ticket shot that could not be saved: nothing happens to it without the person saying so. */
@Composable
private fun UnsavedTicketDialog(container: AppContainer, ticket: UnsavedTicket) {
    AlertDialog(
        onDismissRequest = { container.hideTicket(ticket) },
        title = { Text(stringResource(R.string.ticket_unsaved_title)) },
        text = { Text(stringResource(R.string.ticket_unsaved_text)) },
        confirmButton = {
            TextButton(onClick = { container.retryTicket(ticket) }) { Text(stringResource(R.string.retry)) }
        },
        dismissButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { container.saveTicketToGallery(ticket) }) {
                    Text(stringResource(R.string.ticket_to_gallery))
                }
                TextButton(onClick = { container.hideTicket(ticket) }) { Text(stringResource(R.string.not_now)) }
            }
        },
    )
}

private fun scanInvitation(context: Context, onRead: (String) -> Unit, onUnavailable: () -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
        .enableAutoZoom()
        .build()
    // Play services shows its own camera screen, so the app needs no camera permission.
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { onRead(it.rawValue.orEmpty()) }
        .addOnFailureListener { onUnavailable() }
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.invite_chooser)))
}

private fun share(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("application/pdf")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.share_chooser)))
}
