package com.cortins.carlostravels.data.connection

import android.util.Log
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
import com.cortins.carlostravels.data.sync.TripScope
import com.cortins.carlostravels.data.sync.Item
import com.cortins.carlostravels.data.sync.TokenProvider
import com.cortins.carlostravels.data.sync.UploadSessions
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.GroupKind
import com.cortins.carlostravels.domain.Invitation
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.ServerInvitation
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
 * Where one group's trips are shared, and the running of it. Everything local works without
 * this class: a failure here is recorded and shown, never thrown at the screens that edit trips.
 * [Connections] has one for each group of the phone.
 */
class ConnectionManager internal constructor(private val all: Connections, val groupId: String) {
    private val repository = all.repository
    private val images = all.images
    private val settings = all.settings
    val store = all.store(groupId)
    private val secrets = all.secrets
    private val network = all.network
    private val scheduler = all.scheduler
    private val now = all.now
    /** One for the whole phone: the groups run one after another. */
    private val running = all.running
    private val counting = Mutex()
    @Volatile private var counted = false
    private val flow = MutableStateFlow(stored())
    val state: StateFlow<ConnectionState> = flow

    /** The run in course, also when the system started it, or what is left for the next one. */
    private val moving = MutableStateFlow(SyncProgress())
    val progress: StateFlow<SyncProgress> = moving

    @Volatile private var tracker: SyncTracker? = null

    /** A sign-in just made, for which no account is noted yet. */
    @Volatile private var offered: TokenProvider? = null

    private val trips = object : TripScope {
        override val namespace = "$groupId/"

        override fun owns(tripId: String) = settings.groupOf(tripId) == groupId

        /**
         * A trip new to this phone becomes this group's. One that was already here, in another
         * group or in none, is not to be touched from here.
         */
        override suspend fun accept(tripId: String): Boolean {
            val owner = settings.groupOf(tripId)
            if (owner != null) return owner == groupId
            if (settings.wasInAGroup(tripId) || repository.knows(tripId)) return false
            settings.setTripGroup(tripId, groupId)
            return true
        }
    }

    private val group: Group? get() = settings.group(groupId)

    private fun stored(syncing: Boolean = false, pending: Int = 0) = ConnectionState(
        kind = store.kind, server = store.server, account = store.account, syncing = syncing,
        online = network.online(), lastSync = store.lastSync, problem = store.problem, pending = pending,
        used = store.used, quota = store.quota, needsUpdate = store.needsUpdate, wifiOnly = store.wifiOnly, metered = !network.unmetered(),
        iosClientId = all.project.iosClientId,
        counted = counted || store.kind == Kind.LOCAL,
    )

    internal fun publish(syncing: Boolean = flow.value.syncing) {
        flow.update { stored(syncing, it.pending) }
    }

    /** Reads again what may have changed outside: the network and what is waiting. */
    suspend fun refresh() = counting.withLock {
        if (group == null) return@withLock
        val local = engine(Unreachable)
        val pending = if (store.kind == Kind.LOCAL) 0 else local.pending()
        val items = if (store.kind == Kind.LOCAL) emptyList() else local.remaining()
        // What was added during a run joins its totals.
        tracker?.include(items) ?: run { moving.value = SyncTracker.waiting(items) }
        counted = true
        flow.update { stored(it.syncing, pending) }
    }

    /** Kept only when well formed; surrounding spaces from pasting are fine. It serves every group. */
    fun keepIosClientId(typed: String) = all.keepIosClientId(typed)

    fun setWifiOnly(wifiOnly: Boolean) {
        store.wifiOnly = wifiOnly
        publish()
        if (store.kind != Kind.LOCAL) scheduler.changed()
    }

    private fun destination(): String = when (store.kind) {
        Kind.LOCAL -> ""
        Kind.DRIVE -> "drive:$groupId"
        Kind.SERVER -> "server:${store.server}:$groupId"
    }

    private fun engine(transport: SyncTransport, counter: SyncTracker = SyncTracker()) =
        SyncEngine(repository, transport, images::file, images::originalFile, destination(), counter, trips)

    private fun originalsAllowed(): Boolean {
        if (all.inTheWay) paused = true
        return !paused && (!store.wifiOnly || network.unmetered())
    }

    /** The run in course left its originals for later, to let a change of connection through. */
    @Volatile private var paused = false

    private val sessions = object : UploadSessions {
        override suspend fun load(key: String) = repository.meta("$groupId/$key")?.takeIf { it.isNotEmpty() }

        override suspend fun save(key: String, value: String) = repository.setMeta("$groupId/$key", value)
    }

    private fun serverApi(address: String, token: String?) = ServerApi(all.serverUrl(address), all.client, token)

    private fun driveApi(tokens: TokenProvider) = DriveApi(all.client, tokens, all.driveBase)

    /** The permission of this group's account, never of another: not even of a sign-in not yet taken. */
    private fun driveApi() = driveApi(all.tokens(store.account))

    /** For looking around and connecting. */
    private fun signInApi() = driveApi(offered ?: all.tokens(store.account))

    /** Whose permission it is; refused when this group already uses another account. */
    private suspend fun accountOf(api: DriveApi): String {
        val account = api.account() ?: throw SyncException(Problem.SIGN_IN_NEEDED)
        refuseOther(account)
        return account
    }

    private fun refuseOther(account: String) {
        val known = store.account ?: return
        if (store.kind == Kind.DRIVE && !known.equals(account, ignoreCase = true)) {
            throw SyncException(Problem.OTHER_ACCOUNT)
        }
    }

    private fun token() = secrets.read(tokenName(groupId))

    /** A new one for each use; null when this phone shares with nobody. */
    private fun transport(): SyncTransport? = when (store.kind) {
        Kind.LOCAL -> null
        Kind.DRIVE -> group?.let { DriveTransport(driveApi(), it, sessions, ::originalsAllowed) }
        Kind.SERVER -> {
            val token = token() ?: throw SyncException(Problem.UNAUTHORIZED)
            ServerTransport(serverApi(checkNotNull(store.server), token), ::originalsAllowed)
        }
    }

    /**
     * Sends and receives. Safe to call at any time and from anywhere: runs one at a time, and a
     * run cut short is finished by the next.
     */
    suspend fun sync() {
        all.ready()
        running.withLock { run() }
    }

    private suspend fun run() {
        if (store.kind == Kind.LOCAL || group == null) return
        publish(syncing = true)
        paused = false
        try {
            run {
                val transport = transport() ?: return@run
                // Before anything is sent: whatever Google gave has to be this group's.
                if (store.kind == Kind.DRIVE) accountOf(driveApi())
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
        if (paused) scheduler.changed()
        if (store.wifiOnly && !network.unmetered() && flow.value.pending > 0) scheduler.originalsWaiting()
    }

    /** Never logs addresses, tokens or contents: only what kind of failure it was. */
    fun problemOf(e: Throwable): Problem {
        val problem = (e as? SyncException)?.problem ?: if (e is IOException) Problem.UNREACHABLE else Problem.UNKNOWN
        if (problem == Problem.UNKNOWN) Log.e("CarlosTravels", "Synchronisation failed: ${e.javaClass.simpleName}")
        val lost = problem == Problem.UNREACHABLE || problem == Problem.BAD_ADDRESS
        return if (lost && !network.online()) Problem.NO_INTERNET else problem
    }

    /** Is there a Carlos Travels server at this address? */
    suspend fun probe(address: String) {
        serverApi(address, null).info()
    }

    /**
     * Exchanges a single use code for this phone's own key. [invited] is the group named by an
     * invitation, when there was one; it must be this one. A typed code may turn out to be of
     * another group of that server: then it is that one this phone joins, and this one stays.
     */
    suspend fun connectServer(address: String, typed: String, invited: Group? = null): Group {
        if (invited != null && invited.id != groupId) return all.of(invited.id).connectServer(address, typed, invited)
        return settling {
            // As printed by the server, in groups with hyphens; spaces or lowercase are fine too.
            val code = typed.uppercase().filter { it in 'A'..'Z' || it in '2'..'7' }
            val api = serverApi(address, null)
            api.info()
            val own = group
            if (own != null && store.kind == Kind.SERVER && store.server == address && stillPaired(address)) {
                return@settling own
            }
            val name = all.deviceName()
            suspend fun pair(group: Group?) = api.pair(code, repository.deviceId, name, group?.id, group?.name)
            // Only the first phone of a group on a server names it: its code is refused without.
            // Any other code must arrive without one, so that it can join a different group.
            val paired = try {
                pair(invited)
            } catch (e: SyncException) {
                if (e.problem != Problem.BAD_REQUEST || invited != null) throw e
                pair(own ?: throw SyncException(Problem.NEEDS_FAMILY))
            }
            val named = settings.group(paired.familyId)
                ?: Group(paired.familyId, paired.familyName, invited?.kind ?: GroupKind.FAMILY)
            all.of(named.id).adoptServer(address, paired.token, named)
            named
        }
    }

    private suspend fun adoptServer(address: String, token: String, named: Group) {
        revokeHere(address)
        secrets.write(tokenName(groupId), token)
        store.use(Kind.SERVER, address)
        if (group == null) settings.saveGroup(named)
        connected()
    }

    /**
     * Runs to its end even if the screen that asked goes away, as when the phone is turned: a
     * code works only once, and half a change would leave the phone connected without its jobs.
     */
    private suspend fun <T> settling(block: suspend () -> T): T {
        all.ready()
        return all.firstInLine { withContext(NonCancellable + Dispatchers.IO) { block() } }
    }

    private suspend fun stillPaired(address: String): Boolean {
        val token = token() ?: return false
        return try {
            serverApi(address, token).family()
            true
        } catch (e: SyncException) {
            if (e.problem != Problem.UNAUTHORIZED) throw e
            false
        }
    }

    /** A sign-in the person has just made, to be used until the account is noted. */
    fun offer(tokens: TokenProvider?) {
        offered = tokens
    }

    /** The groups already kept in the Google account that has just agreed. */
    suspend fun driveFamilies(): List<Group> = DriveTransport.families(signInApi())

    /** The sign-in of a group already in Drive: it only renews its own account. */
    suspend fun renew() = settling {
        val api = signInApi()
        offered = null
        val account = accountOf(api)
        if (store.account == null) store.account = account
        store.problem = null
        publish()
    }

    /** Keeps [target] in that account: this group, or one found there. */
    suspend fun connectDrive(target: Group) = settling {
        val api = signInApi()
        val account = api.account() ?: throw SyncException(Problem.SIGN_IN_NEEDED)
        // Proves that the API is enabled and files can be listed before anything changes.
        DriveTransport.families(api)
        all.of(target.id).refuseOther(account)
        all.of(target.id).adoptDrive(account, target)
        offered = null
    }

    private suspend fun adoptDrive(account: String, target: Group) {
        revokeHere(null)
        secrets.write(tokenName(groupId), null)
        store.use(Kind.DRIVE)
        store.account = account
        if (group == null) settings.saveGroup(target)
        connected()
    }

    private suspend fun connected() {
        store.wizard = null
        engine(Unreachable).prepare()
        refresh()
        all.connectionsChanged()
        scheduler.start()
    }

    /** At the start of the process: a change of place may have been cut before this. */
    internal suspend fun started() {
        engine(Unreachable).prepare()
        refresh()
    }

    /** Stops sharing from this phone. Nothing is deleted anywhere. */
    suspend fun disconnect() = settling {
        forget()
        refresh()
    }

    /** Gives up the key and every trace of the place. Only inside [Connections.running]. */
    internal suspend fun forget() {
        revokeHere(null)
        secrets.write(tokenName(groupId), null)
        store.use(Kind.LOCAL)
        publish()
        all.connectionsChanged()
        if (!all.anyConnected()) scheduler.stop()
    }

    /**
     * Gives up this phone's key of the server being left, so that it can be paired again later.
     * Best effort: without network the key just stays unused on that server.
     */
    private suspend fun revokeHere(next: String?) {
        val old = store.server ?: return
        if (store.kind != Kind.SERVER || old == next) return
        val token = token() ?: return
        try {
            serverApi(old, token).revoke(repository.deviceId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            // Nothing to do about it from here.
        }
    }

    /** What the mailbox has not confirmed of this group's trips. Only inside [Connections.running]. */
    internal suspend fun unsent(): List<Item> {
        val local = engine(Unreachable)
        local.prepare()
        return local.remaining().filter { it.up }
    }

    /** "Probar conexión": null when everything works, else what fails. */
    suspend fun test(): Problem? = try {
        when (store.kind) {
            Kind.LOCAL -> Unit
            Kind.DRIVE -> {
                accountOf(driveApi())
                DriveTransport.families(driveApi())
            }
            Kind.SERVER -> {
                val address = checkNotNull(store.server)
                serverApi(address, null).info()
                serverApi(address, token() ?: throw SyncException(Problem.UNAUTHORIZED)).family()
            }
        }
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        problemOf(e)
    }

    private fun paired(): ServerApi =
        serverApi(checkNotNull(store.server), token() ?: throw SyncException(Problem.UNAUTHORIZED))

    suspend fun devices(): List<ServerDevice> = paired().devices()

    suspend fun revoke(deviceId: String) = paired().revoke(deviceId)

    /** A single use invitation to the server, and when it stops working. */
    suspend fun invite(): Pair<String, Long> {
        val family = checkNotNull(group)
        val invite = paired().invite()
        // Built here: the server's own link is not trusted to say where to go.
        val server = ServerInvitation(checkNotNull(store.server), invite.code)
        return Invitation.https(family, server) to invite.expiresAt
    }

    suspend fun missingOriginals(): List<MissingOriginal> = repository.tripList().filter { trips.owns(it.id) }.flatMap { trip ->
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

}
