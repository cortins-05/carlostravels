package com.cortins.carlostravels.data.connection

import android.content.Context
import com.cortins.carlostravels.data.Settings
import com.cortins.carlostravels.data.TripRepository
import com.cortins.carlostravels.data.media.ImageStore
import com.cortins.carlostravels.data.sync.Item
import com.cortins.carlostravels.data.sync.Load
import com.cortins.carlostravels.data.sync.SyncProgress
import com.cortins.carlostravels.data.sync.TokenProvider
import com.cortins.carlostravels.data.sync.syncHttpClient
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.Invitation
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** One group with how its sharing goes. */
data class GroupStatus(val group: Group, val state: ConnectionState, val progress: SyncProgress = SyncProgress())

/** What would be lost by taking a group's trips off this phone. */
data class Unsent(val changes: Int, val photos: Int, val originals: Int) {
    val nothing get() = changes == 0 && photos == 0 && originals == 0
}

/**
 * The connection of every group of this phone. Each has its own place, credentials and notes,
 * and they run one after another, so that one that fails does not stop the rest.
 */
class Connections(
    private val context: Context,
    internal val repository: TripRepository,
    internal val images: ImageStore,
    internal val settings: Settings,
    internal val secrets: SecretStore,
    internal val network: NetworkStatus,
    internal val scheduler: SyncScheduler,
    /** The Drive permission of one account; null stands for the one just being chosen. */
    internal val tokens: (account: String?) -> TokenProvider,
    private val scope: CoroutineScope,
    internal val deviceName: () -> String = { "Android" },
    internal val client: OkHttpClient = syncHttpClient(),
    internal val driveBase: HttpUrl = "https://www.googleapis.com/".toHttpUrl(),
    internal val serverUrl: (String) -> HttpUrl = { it.toHttpUrl() },
    internal val now: () -> Long = System::currentTimeMillis,
) {
    internal val running = Mutex()

    /** Changes of connection asked for by a person: originals, which can take hours, make way. */
    private val waiting = AtomicInteger()
    internal val inTheWay get() = waiting.get() > 0

    /** Takes the next turn. An upload of originals stops at its next piece and goes on later. */
    internal suspend fun <T> firstInLine(block: suspend () -> T): T {
        waiting.incrementAndGet()
        try {
            running.lock()
        } finally {
            waiting.decrementAndGet()
        }
        return try {
            block()
        } finally {
            running.unlock()
        }
    }

    private val converting = Mutex()
    internal val project: AppGoogleProject
    private val managers = ConcurrentHashMap<String, ConnectionManager>()

    /** Ids of the groups that share with somewhere. */
    private val shared: MutableStateFlow<Set<String>>

    init {
        settings.legacyGroup?.let { convertConnection(context, it, secrets) }
        project = AppGoogleProject(context)
        shared = MutableStateFlow(readShared())
    }

    internal fun store(groupId: String) = ConnectionStore(context, groupId)

    fun of(groupId: String): ConnectionManager = managers.getOrPut(groupId) { ConnectionManager(this, groupId) }

    private fun each() = settings.groups.value.map { of(it.id) }

    private fun readShared() = settings.groups.value.map { it.id }.filter { store(it).kind != Kind.LOCAL }.toSet()

    internal fun connectionsChanged() {
        shared.value = readShared()
    }

    internal fun anyConnected() = readShared().isNotEmpty()

    /** Every group with its state, oldest first. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val overview: StateFlow<List<GroupStatus>> = settings.groups.flatMapLatest { groups ->
        if (groups.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(
                groups.map { group ->
                    val manager = of(group.id)
                    combine(manager.state, manager.progress) { state, progress -> GroupStatus(group, state, progress) }
                },
            ) { it.toList() }
        }
    }.stateIn(
        scope, SharingStarted.Eagerly,
        settings.groups.value.map { GroupStatus(it, of(it.id).state.value) },
    )

    init {
        scope.launch {
            ready()
            running.withLock { each().filter { it.store.kind != Kind.LOCAL }.forEach { it.started() } }
        }
        // Only a phone that shares watches its database for things to send.
        scope.launch {
            shared.collectLatest { connected ->
                if (connected.isEmpty()) return@collectLatest
                repository.changes().drop(1).collect {
                    if (repository.outbox().any { settings.groupOf(it.tripId) in connected }) scheduler.changed()
                    connected.forEach { of(it).refresh() }
                }
            }
        }
    }

    /** Notes which trips belonged to the single family of 0.2.0. Before anything is sent. */
    suspend fun ready() {
        if (settings.legacyGroup == null) return
        converting.withLock {
            if (settings.legacyGroup != null) {
                settings.legacyDone(repository.knownTripIds().filter { settings.groupOf(it) == null })
                connectionsChanged()
                if (anyConnected()) scheduler.changed()
            }
        }
    }

    fun keepIosClientId(typed: String) {
        val value = typed.trim()
        if (!Invitation.isIosClientId(value)) return
        project.iosClientId = value
        managers.values.forEach { it.publish() }
    }

    /** Sends and receives, group after group. Each records its own failure. */
    suspend fun sync() {
        ready()
        each().forEach { it.sync() }
    }

    suspend fun refresh() {
        ready()
        each().forEach { it.refresh() }
    }

    /** Synchronises now and every time the network comes back or stops being paid by volume. */
    suspend fun watch() {
        ready()
        shared.collectLatest { connected ->
            if (connected.isEmpty()) return@collectLatest
            network.changes().onStart { emit(Unit) }
                .map { network.online() to network.unmetered() }
                .distinctUntilChanged()
                .collect { (online, _) -> if (online) sync() else refresh() }
        }
    }

    /** The group of a trip, for what is asked about one. */
    fun ofTrip(tripId: String): ConnectionManager? = settings.groupOf(tripId)?.let(::of)

    /** One original, when someone asks to see it. False when its group cannot give it. */
    suspend fun fetchOriginal(mediaId: String): Boolean {
        for (manager in each()) {
            if (manager.missingOriginals().any { it.photo.mediaId == mediaId }) return manager.fetchOriginal(mediaId)
        }
        return true
    }

    suspend fun missingOriginals(): List<MissingOriginal> = each().flatMap { it.missingOriginals() }

    suspend fun unsent(groupId: String): Unsent {
        ready()
        return firstInLine { count(of(groupId).unsent()) }
    }

    private fun count(items: List<Item>) = Unsent(
        items.count { it.load == Load.CHANGES }, items.count { it.load == Load.PHOTOS },
        items.count { it.load == Load.ORIGINALS },
    )

    /**
     * Takes this phone out of a group. Nothing is deleted anywhere else. With [removeTrips] they
     * leave this phone too, which is only done when everything has been uploaded: false if not.
     */
    suspend fun leave(groupId: String, removeTrips: Boolean): Boolean {
        ready()
        return firstInLine {
            withContext(NonCancellable + Dispatchers.IO) {
                val manager = of(groupId)
                if (removeTrips && manager.unsent().isNotEmpty()) return@withContext false
                val trips = settings.tripGroups.value.filterValues { it == groupId }.keys.toSet()
                manager.forget()
                manager.store.clear()
                if (removeTrips) erase(trips)
                // Its notes of what was sent and read: coming back starts again.
                repository.eraseMeta("$groupId/")
                settings.dropGroup(groupId, trips, removeTrips)
                managers.remove(groupId)
                connectionsChanged()
                true
            }
        }
    }

    private suspend fun erase(trips: Set<String>) {
        suspend fun pictures(wanted: (String) -> Boolean) = repository.tripList().filter { wanted(it.id) }.flatMap { trip ->
            val state = repository.tripStateNow(trip.id)
            state?.photos.orEmpty().map { it.value.mediaId } + state?.receipts.orEmpty().map { it.value.mediaId }
        }.toSet()

        val gone = pictures { it in trips } - pictures { it !in trips }
        repository.erase(trips)
        gone.forEach(images::delete)
    }

    /** Puts a trip that never had a group in one. Once done it stays there. */
    suspend fun moveTrip(tripId: String, groupId: String) {
        if (settings.groupOf(tripId) != null || settings.wasInAGroup(tripId) || settings.group(groupId) == null) return
        settings.setTripGroup(tripId, groupId)
        repository.requeue(listOf(tripId))
        val manager = of(groupId)
        manager.refresh()
        if (manager.store.kind != Kind.LOCAL) scheduler.changed()
    }
}
