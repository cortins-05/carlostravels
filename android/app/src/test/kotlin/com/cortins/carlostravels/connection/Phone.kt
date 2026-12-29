package com.cortins.carlostravels.connection

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.Settings
import com.cortins.carlostravels.data.TripRepository
import com.cortins.carlostravels.data.connection.ConnectionManager
import com.cortins.carlostravels.data.connection.ConnectionStore
import com.cortins.carlostravels.data.connection.Connections
import com.cortins.carlostravels.data.connection.NetworkStatus
import com.cortins.carlostravels.data.connection.SecretStore
import com.cortins.carlostravels.data.connection.SyncScheduler
import com.cortins.carlostravels.data.db.AppDatabase
import com.cortins.carlostravels.data.media.ImageStore
import com.cortins.carlostravels.data.sync.TokenProvider
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.Member
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.OriginalFile
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Trip
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

class FakeNetwork : NetworkStatus {
    @Volatile var connected = true
    @Volatile var free = true
    val events = MutableSharedFlow<Unit>(extraBufferCapacity = 16)

    override fun online() = connected

    override fun unmetered() = connected && free

    override fun changes(): Flow<Unit> = events

    fun set(connected: Boolean, free: Boolean = this.free) {
        this.connected = connected
        this.free = free
        events.tryEmit(Unit)
    }
}

class FakeScheduler : SyncScheduler {
    @Volatile var changes = 0
    @Volatile var waiting = 0
    @Volatile var started = false

    override fun changed() {
        changes++
    }

    override fun originalsWaiting() {
        waiting++
    }

    override fun start() {
        started = true
    }

    override fun stop() {
        started = false
    }
}

class FakeSecrets : SecretStore {
    val values = mutableMapOf<String, String>()
    var onWrite: () -> Unit = {}

    override fun read(name: String) = values[name]

    override fun write(name: String, value: String?) {
        if (value == null) values.remove(name) else values[name] = value
        onWrite()
    }
}

/** Gives each simulated phone its own preferences and files. */
private class PhoneContext(base: Context, private val phone: String, private val root: File) : ContextWrapper(base) {
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        super.getSharedPreferences("$phone-$name", mode)

    override fun getFilesDir() = File(root, "files").apply { mkdirs() }

    override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
}

/**
 * A whole phone below the screens: its own database on disk, files, preferences and connection.
 * [restart] is the death of the process: only what was written survives.
 */
class Phone(
    val name: String,
    folder: File,
    private val client: OkHttpClient,
    private val serverUrl: (String) -> HttpUrl = { it.toHttpUrl() },
    private val tokens: TokenProvider = object : TokenProvider {
        override suspend fun token() = "unused"

        override suspend fun invalidate(token: String) = Unit
    },
    private val driveBase: HttpUrl = "https://www.googleapis.com/".toHttpUrl(),
) : AutoCloseable {
    private val root = File(folder, name)
    val context: Context = PhoneContext(ApplicationProvider.getApplicationContext(), "$name-${root.path.hashCode()}", root)

    /** How wrong this phone's clock is, in milliseconds. */
    @Volatile var clockError = 0L
    val network = FakeNetwork()
    val scheduler = FakeScheduler()
    val secrets = FakeSecrets()

    private lateinit var db: AppDatabase
    private lateinit var scope: CoroutineScope
    lateinit var settings: Settings
    lateinit var connections: Connections
    lateinit var repository: TripRepository
    lateinit var images: ImageStore

    /** The first group, which for most tests is the only one. */
    val family: Group? get() = settings.groups.value.firstOrNull()
    val connection: ConnectionManager get() = connections.of(family?.id ?: "none")
    val store: ConnectionStore get() = connection.store

    /** Joins or creates a group; what was already on the phone without one is shared with it. */
    fun saveFamily(group: Group) {
        settings.saveGroup(group)
        runBlocking { repository.knownTripIds() }.filter { settings.groupOf(it) == null }
            .forEach { settings.setTripGroup(it, group.id) }
    }

    /** The permission given for each account; null is the account chosen when signing in. */
    var accounts: (String?) -> TokenProvider = { tokens }

    init {
        start()
    }

    private fun start() {
        settings = Settings(context)
        db = Room.databaseBuilder(context, AppDatabase::class.java, File(root, "trips.db").apply { parentFile?.mkdirs() }.path)
            .allowMainThreadQueries()
            .build()
        repository = TripRepository(db, settings.deviceId) { System.currentTimeMillis() + clockError }
        images = ImageStore(context)
        scope = CoroutineScope(Job() + Dispatchers.Default)
        connections = Connections(
            context, repository, images, settings, secrets, network, scheduler, { accounts(it) }, scope,
            deviceName = { "Phone $name" }, client = client, driveBase = driveBase, serverUrl = serverUrl,
        )
    }

    fun restart() {
        close()
        start()
    }

    override fun close() {
        scope.cancel()
        db.close()
    }

    suspend fun trip(id: String = TRIP, group: String? = family?.id) {
        if (group != null && settings.groupOf(id) == null) settings.setTripGroup(id, group)
        repository.put(EntityType.TRIP, id, id, Trip("Lisboa", "2026-10-09", "2026-10-12", "EUR"))
        repository.put(EntityType.MEMBER, id, "m1", Member("Uno", "#0B5D53"))
    }

    /** A note may be written here before its trip has arrived; the app cannot, this is a test. */
    suspend fun note(id: String, text: String, trip: String = TRIP) =
        family?.let { if (settings.groupOf(trip) == null && !repository.knows(trip)) settings.setTripGroup(trip, it.id) }.let {
            repository.put(EntityType.NOTE, trip, id, Note("m1", text, 1, "2026-10-09"))
        }

    suspend fun category(id: String, name: String, trip: String = TRIP) =
        repository.put(EntityType.CATEGORY, trip, id, Category(name, "label", "#0B5D53"))

    suspend fun categoryName(id: String, trip: String = TRIP) = state(trip)?.categories?.entity(id)?.name

    suspend fun expense(id: String, amount: Long) = repository.put(
        EntityType.EXPENSE, TRIP, id,
        Expense("m1", "m1", "Cena", amount, "EUR", "1", "food", "2026-10-09", listOf("m1")),
    )

    /** A photo as the app keeps it: a reduced picture and the untouched original. */
    suspend fun photo(mediaId: String, originalBytes: Int = 300_000, trip: String = TRIP) {
        val reduced = jpeg(mediaId.hashCode(), 20_000)
        images.file(mediaId).apply { parentFile?.mkdirs() }.writeBytes(reduced)
        val original = images.originalFile(mediaId, "jpg").apply { parentFile?.mkdirs() }
        original.writeBytes(jpeg(mediaId.hashCode() + 1, originalBytes))
        repository.put(
            EntityType.PHOTO, trip, "p-$mediaId",
            Photo(
                mediaId, "m1", 1, "2026-10-09", width = 4, height = 3,
                original = OriginalFile("jpg", "image/jpeg", original.length(), ImageStore.sha256(original)),
            ),
        )
    }

    suspend fun state(trip: String = TRIP) = repository.tripStateNow(trip)

    /** Everything that should be the same on every phone, as text. */
    suspend fun picture(): String = repository.tripList().sortedBy { it.id }.map { trip ->
        val state = checkNotNull(repository.tripStateNow(trip.id))
        buildString {
            append(trip.id).append(' ').append(state.trip.value)
            state.members.sortedBy { it.id }.forEach { append("\n ").append(it.id).append(it.value) }
            state.notes.sortedBy { it.id }.forEach { append("\n ").append(it.id).append(it.value) }
            state.photos.sortedBy { it.id }.forEach { append("\n ").append(it.id).append(it.value) }
            state.expenses.sortedBy { it.id }.forEach { append("\n ").append(it.id).append(it.value) }
            state.storedCategories.sortedBy { it.id }.forEach { append("\n ").append(it.id).append(it.value) }
        }
    }.joinToString("\n")

    companion object {
        const val TRIP = "11111111-1111-4111-8111-111111111111"
        const val OTHER_TRIP = "22222222-2222-4222-8222-222222222222"

        /** Identifiers of pictures are UUIDs, and the server insists. */
        fun uuid(name: String) = java.util.UUID.nameUUIDFromBytes(name.toByteArray()).toString()

        fun jpeg(seed: Int, size: Int): ByteArray = Random(seed).nextBytes(size).also {
            it[0] = 0xFF.toByte()
            it[1] = 0xD8.toByte()
            it[size - 2] = 0xFF.toByte()
            it[size - 1] = 0xD9.toByte()
        }
    }
}
