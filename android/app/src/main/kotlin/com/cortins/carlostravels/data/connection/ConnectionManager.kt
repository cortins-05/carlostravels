package com.cortins.carlostravels.data.connection

import android.util.Log
import com.cortins.carlostravels.data.Settings
import com.cortins.carlostravels.data.TripRepository
import com.cortins.carlostravels.data.media.ImageStore
import com.cortins.carlostravels.data.sync.DriveApi
import com.cortins.carlostravels.data.sync.DriveTransport
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.ServerApi
import com.cortins.carlostravels.data.sync.ServerDevice
import com.cortins.carlostravels.data.sync.ServerTransport
import com.cortins.carlostravels.data.sync.SyncEngine
import com.cortins.carlostravels.data.sync.SyncException
import com.cortins.carlostravels.data.sync.SyncProgress
import com.cortins.carlostravels.data.sync.SyncTracker
import com.cortins.carlostravels.data.sync.SyncTransport
import com.cortins.carlostravels.data.sync.TokenProvider
import com.cortins.carlostravels.data.sync.UploadSessions
import com.cortins.carlostravels.data.sync.syncHttpClient
import com.cortins.carlostravels.domain.Family
import com.cortins.carlostravels.domain.Invitation
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.ServerInvitation
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** What the screens show about the connection. */
data class ConnectionState(
    val kind: Kind = Kind.LOCAL,
    val server: String? = null,
    val account: String? = null,
    val syncing: Boolean = false,
    val online: Boolean = true,
    val lastSync: Long? = null,
    val problem: Problem? = null,
    /** Things on this phone that the mailbox has not confirmed. */
    val pending: Int = 0,
    val used: Long? = null,
    val quota: Long? = null,
    val needsUpdate: Boolean = false,
    val wifiOnly: Boolean = true,
    /** On a network paid by volume, where originals wait if [wifiOnly]. */
    val metered: Boolean = false,
    val iosClientId: String? = null,
    /** False until this process has looked at what is waiting: [pending] says nothing yet. */
    val counted: Boolean = true,
)

/** A photo whose original is not on this phone. */
data class MissingOriginal(val tripId: String, val photo: Photo)

/**
 * Where this phone's trips are shared, and the running of it. Everything local works without
 * this class: a failure here is recorded and shown, never thrown at the screens that edit trips.
 */
class ConnectionManager(
    private val repository: TripRepository,
    private val images: ImageStore,
    private val settings: Settings,
    private val store: ConnectionStore,
    private val secrets: SecretStore,
    private val network: NetworkStatus,
    private val scheduler: SyncScheduler,
    private val tokens: TokenProvider,
    private val scope: CoroutineScope,
    private val deviceName: () -> String = { "Android" },
    private val client: OkHttpClient = syncHttpClient(),
    private val driveBase: HttpUrl = "https://www.googleapis.com/".toHttpUrl(),
    private val serverUrl: (String) -> HttpUrl = { it.toHttpUrl() },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val running = Mutex()
    private val counting = Mutex()
    @Volatile private var counted = false
    private val flow = MutableStateFlow(stored())
    val state: StateFlow<ConnectionState> = flow

    /** The run in course, also when the system started it, or what is left for the next one. */
    private val moving = MutableStateFlow(SyncProgress())
    val progress: StateFlow<SyncProgress> = moving

    @Volatile private var tracker: SyncTracker? = null

    init {
        scope.launch { settings.family.collectLatest { familyChanged(it) } }
        // Only a connected phone watches its database for things to send.
        scope.launch {
            flow.map { it.kind }.distinctUntilChanged().collectLatest { kind ->
                if (kind == Kind.LOCAL) return@collectLatest
                repository.changes().drop(1).collect {
                    if (repository.outbox().isNotEmpty()) scheduler.changed()
                    refresh()
                }
            }
        }
    }

    private fun stored(syncing: Boolean = false, pending: Int = 0) = ConnectionState(
        kind = store.kind, server = store.server, account = store.account, syncing = syncing,
        online = network.online(), lastSync = store.lastSync, problem = store.problem, pending = pending,
        used = store.used, quota = store.quota, needsUpdate = store.needsUpdate, wifiOnly = store.wifiOnly, metered = !network.unmetered(),
        iosClientId = settings.family.value?.let { store.iosClientId(it.id) },
        counted = counted || store.kind == Kind.LOCAL,
    )

    private fun publish(syncing: Boolean = flow.value.syncing) {
        flow.update { stored(syncing, it.pending) }
    }

    /** Reads again what may have changed outside: the network and what is waiting. */
    suspend fun refresh() = counting.withLock {
        val local = engine(Unreachable)
        val pending = if (store.kind == Kind.LOCAL) 0 else local.pending()
        val items = if (store.kind == Kind.LOCAL) emptyList() else local.remaining()
        // What was added during a run joins its totals.
        tracker?.include(items) ?: run { moving.value = SyncTracker.waiting(items) }
        counted = true
        flow.update { stored(it.syncing, pending) }
    }

    /** Synchronises now and every time the network comes back or stops being paid by volume. */
    suspend fun watch() {
        flow.map { it.kind }.distinctUntilChanged().collectLatest { kind ->
            if (kind == Kind.LOCAL) return@collectLatest
            network.changes().onStart { emit(Unit) }
                .map { network.online() to network.unmetered() }
                .distinctUntilChanged()
                .collect { (online, _) -> if (online) sync() else refresh() }
        }
    }

    /** Kept only when well formed; surrounding spaces from pasting are fine. */
    fun keepIosClientId(familyId: String, typed: String) {
        val value = typed.trim()
        if (!Invitation.isIosClientId(value)) return
        store.setIosClientId(familyId, value)
        publish()
    }

    fun setWifiOnly(wifiOnly: Boolean) {
        store.wifiOnly = wifiOnly
        publish()
        if (store.kind != Kind.LOCAL) scheduler.changed()
    }

    private fun destination(): String = when (store.kind) {
        Kind.LOCAL -> ""
        Kind.DRIVE -> "drive:${store.familyId}"
        Kind.SERVER -> "server:${store.server}:${store.familyId}"
    }

    private fun engine(transport: SyncTransport, counter: SyncTracker = SyncTracker()) =
        SyncEngine(repository, transport, images::file, images::originalFile, destination(), counter)

    private fun originalsAllowed() = !store.wifiOnly || network.unmetered()

    private val sessions = object : UploadSessions {
        override suspend fun load(key: String) = repository.meta(key)?.takeIf { it.isNotEmpty() }

        override suspend fun save(key: String, value: String) = repository.setMeta(key, value)
    }

    private fun serverApi(address: String, token: String?) = ServerApi(serverUrl(address), client, token)

    private fun driveApi() = DriveApi(client, tokens, driveBase)

    /** A new one for each use; null when this phone shares with nobody. */
    private fun transport(): SyncTransport? = when (store.kind) {
        Kind.LOCAL -> null
        Kind.DRIVE -> settings.family.value?.let { DriveTransport(driveApi(), it, sessions, ::originalsAllowed) }
        Kind.SERVER -> {
            val token = secrets.read(TOKEN) ?: throw SyncException(Problem.UNAUTHORIZED)
            ServerTransport(serverApi(checkNotNull(store.server), token), ::originalsAllowed)
        }
    }

    /**
     * Sends and receives. Safe to call at any time and from anywhere: runs one at a time, and a
     * run cut short is finished by the next.
     */
    suspend fun sync() = running.withLock {
        if (store.kind == Kind.LOCAL) return@withLock
        publish(syncing = true)
        try {
            run {
                val transport = transport() ?: return@run
                val counter = SyncTracker({ moving.value = it })
                tracker = counter
                val report = engine(transport, counter).sync(originalsAllowed())
                store.lastSync = now()
                store.problem = report.problem
                store.needsUpdate = report.needsUpdate
                transport.space()?.let {
                    store.used = it.used
                    store.quota = it.total
                }
            }
        } catch (e: CancellationException) {
            tracker = null
            moving.update { it.copy(running = false) }
            flow.update { it.copy(syncing = false) }
            // Usually the app has just been left: the system does the rest.
            if (store.kind != Kind.LOCAL) scheduler.changed()
            throw e
        } catch (e: Exception) {
            store.problem = problemOf(e)
        }
        tracker = null
        refresh()
        flow.update { it.copy(syncing = false) }
        if (store.wifiOnly && !network.unmetered() && flow.value.pending > 0) scheduler.originalsWaiting()
    }

    /** Never logs addresses, tokens or contents: only what kind of failure it was. */
    fun problemOf(e: Throwable): Problem {
        val problem = (e as? SyncException)?.problem ?: if (e is IOException) Problem.UNREACHABLE else Problem.UNKNOWN
        if (problem == Problem.UNKNOWN) Log.e("CarlosTravels", "Synchronisation failed: ${e.javaClass.simpleName}")
        val lost = problem == Problem.UNREACHABLE || problem == Problem.BAD_ADDRESS
        return if (lost && !network.online()) Problem.NO_INTERNET else problem
    }

    private suspend fun familyChanged(family: Family?) {
        publish()
        if (family == null || store.kind == Kind.LOCAL) return
        running.withLock {
            // Read again: connecting, which also holds the lock, may have changed it meanwhile.
            val current = settings.family.value ?: return
            val moved = store.kind != Kind.LOCAL && store.familyId != current.id
            if (moved) {
                when (store.kind) {
                    // The new family's things go to its own space in the same Drive.
                    Kind.DRIVE -> store.use(Kind.DRIVE, current.id)
                    // The server's key belongs to the family that was left.
                    Kind.SERVER -> forget()
                    Kind.LOCAL -> Unit
                }
            }
            // Also at every start: a change of place may have been cut before this.
            engine(Unreachable).prepare()
            refresh()
            if (moved && store.kind != Kind.LOCAL) scheduler.changed()
        }
    }

    /** Is there a Carlos Travels server at this address? */
    suspend fun probe(address: String) {
        serverApi(address, null).info()
    }

    /**
     * Exchanges a single use code for this phone's own key. The family becomes the server's one.
     * [invited] is the family named by an invitation, when there was one.
     */
    suspend fun connectServer(address: String, typed: String, invited: Family? = null): Family =
        settling {
            // As printed by the server, in groups with hyphens; spaces or lowercase are fine too.
            val code = typed.uppercase().filter { it in 'A'..'Z' || it in '2'..'7' }
            val api = serverApi(address, null)
            api.info()
            val current = settings.family.value
            if (store.kind == Kind.SERVER && store.server == address && current != null &&
                (invited == null || invited.id == current.id) && stillPaired(address)
            ) {
                return@settling current
            }
            val name = deviceName()
            suspend fun pair(family: Family?) =
                api.pair(code, repository.deviceId, name, family?.id, family?.name)
            // Only the first phone of a server names the family: its code is refused without.
            // Any other code must arrive without one, so that it can join a different family.
            val paired = try {
                pair(invited)
            } catch (e: SyncException) {
                if (e.problem != Problem.BAD_REQUEST || invited != null) throw e
                pair(current ?: throw SyncException(Problem.NEEDS_FAMILY))
            }
            leave(address)
            val family = Family(paired.familyId, paired.familyName)
            secrets.write(TOKEN, paired.token)
            store.use(Kind.SERVER, family.id, address)
            settings.saveFamily(family)
            connected()
            family
        }

    /**
     * Runs to its end even if the screen that asked goes away, as when the phone is turned: a
     * code works only once, and half a change would leave the phone connected without its jobs.
     */
    private suspend fun <T> settling(block: suspend () -> T): T =
        running.withLock { withContext(NonCancellable + Dispatchers.IO) { block() } }

    private suspend fun stillPaired(address: String): Boolean {
        val token = secrets.read(TOKEN) ?: return false
        return try {
            serverApi(address, token).family()
            true
        } catch (e: SyncException) {
            if (e.problem != Problem.UNAUTHORIZED) throw e
            false
        }
    }

    /** The families already kept in the Google account that has just agreed. */
    suspend fun driveFamilies(): List<Family> = DriveTransport.families(driveApi())

    /** The Google account signed into, if the token says. */
    suspend fun driveAccount(): String? = driveApi().account()

    suspend fun connectDrive(family: Family) = settling {
        val api = driveApi()
        val account = api.account()
        // Proves that the API is enabled and files can be listed before anything changes.
        DriveTransport.families(api)
        leave(null)
        store.use(Kind.DRIVE, family.id)
        store.account = account
        settings.saveFamily(family)
        connected()
    }

    private suspend fun connected() {
        store.wizard = null
        engine(Unreachable).prepare()
        refresh()
        scheduler.start()
    }

    /** Stops sharing from this phone. Nothing is deleted anywhere. */
    suspend fun disconnect() = settling {
        leave(null)
        forget()
        refresh()
    }

    private fun forget() {
        secrets.write(TOKEN, null)
        store.use(Kind.LOCAL, null)
        scheduler.stop()
    }

    /**
     * Gives up this phone's key of the server being left, so that it can be paired again later.
     * Best effort: without network the key just stays unused on that server.
     */
    private suspend fun leave(next: String?) {
        val old = store.server ?: return
        if (store.kind != Kind.SERVER || old == next) return
        val token = secrets.read(TOKEN) ?: return
        try {
            serverApi(old, token).revoke(repository.deviceId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            // Nothing to do about it from here.
        }
    }

    /** "Probar conexión": null when everything works, else what fails. */
    suspend fun test(): Problem? = try {
        when (store.kind) {
            Kind.LOCAL -> Unit
            Kind.DRIVE -> {
                driveApi().account()
                DriveTransport.families(driveApi())
            }
            Kind.SERVER -> {
                val address = checkNotNull(store.server)
                serverApi(address, null).info()
                serverApi(address, secrets.read(TOKEN) ?: throw SyncException(Problem.UNAUTHORIZED)).family()
            }
        }
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        problemOf(e)
    }

    private fun paired(): ServerApi =
        serverApi(checkNotNull(store.server), secrets.read(TOKEN) ?: throw SyncException(Problem.UNAUTHORIZED))

    suspend fun devices(): List<ServerDevice> = paired().devices()

    suspend fun revoke(deviceId: String) = paired().revoke(deviceId)

    /** A single use invitation to the server, and when it stops working. */
    suspend fun invite(): Pair<String, Long> {
        val family = checkNotNull(settings.family.value)
        val invite = paired().invite()
        // Built here: the server's own link is not trusted to say where to go.
        val server = ServerInvitation(checkNotNull(store.server), invite.code)
        return Invitation.https(family, server) to invite.expiresAt
    }

    suspend fun missingOriginals(): List<MissingOriginal> = repository.tripList().flatMap { trip ->
        repository.tripStateNow(trip.id)?.photos.orEmpty().mapNotNull { record ->
            val original = record.value.original ?: return@mapNotNull null
            val file = images.originalFile(record.value.mediaId, original.ext)
            if (file.exists()) null else MissingOriginal(trip.id, record.value)
        }
    }

    /** One original, when someone asks to see it. False when the mailbox does not have it. */
    suspend fun fetchOriginal(mediaId: String): Boolean = withContext(Dispatchers.IO) {
        val missing = missingOriginals().firstOrNull { it.photo.mediaId == mediaId } ?: return@withContext true
        val transport = transport() ?: return@withContext false
        engine(transport).fetchOriginal(missing.tripId, mediaId, checkNotNull(missing.photo.original))
    }

    /** Before leaving a place: brings here what only it has. Returns how many could not come. */
    suspend fun downloadOriginals(progress: (Int, Int) -> Unit = { _, _ -> }): Int = withContext(Dispatchers.IO) {
        running.withLock {
            val missing = missingOriginals()
            val transport = transport() ?: return@withLock missing.size
            val engine = engine(transport)
            var failed = 0
            missing.forEachIndexed { index, item ->
                progress(index + 1, missing.size)
                val original = checkNotNull(item.photo.original)
                if (!engine.fetchOriginal(item.tripId, item.photo.mediaId, original)) failed++
            }
            failed
        }
    }

    /** For what needs the engine but never the network. */
    private object Unreachable : SyncTransport {
        private fun no(): Nothing = throw SyncException(Problem.UNREACHABLE)

        override suspend fun trips() = no()

        override suspend fun batches(tripId: String) = no()

        override suspend fun readBatch(ref: com.cortins.carlostravels.data.sync.BatchRef) = no()

        override suspend fun writeBatch(ref: com.cortins.carlostravels.data.sync.BatchRef, content: String) = no()

        override suspend fun hasMedia(tripId: String, mediaId: String) = no()

        override suspend fun writeMedia(tripId: String, mediaId: String, source: java.io.File) = no()

        override suspend fun readMedia(tripId: String, mediaId: String, target: java.io.File) = no()

        override suspend fun hasOriginal(tripId: String, mediaId: String, ext: String) = no()

        override suspend fun writeOriginal(tripId: String, mediaId: String, ext: String, source: java.io.File) = no()

        override suspend fun readOriginal(tripId: String, mediaId: String, ext: String, target: java.io.File) = no()
    }

    private companion object {
        const val TOKEN = "serverToken"
    }
}
