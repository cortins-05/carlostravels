package com.cortins.carlostravels.connection

import android.content.Context
import androidx.core.content.edit
import com.cortins.carlostravels.connection.Phone.Companion.uuid
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.connection.tokenName
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.SyncException
import com.cortins.carlostravels.data.sync.TokenProvider
import com.cortins.carlostravels.data.sync.syncHttpClient
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.GroupKind
import com.cortins.carlostravels.domain.Invitation
import com.cortins.carlostravels.domain.Member
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.ui.connection.Answer
import com.cortins.carlostravels.ui.connection.answer
import com.cortins.carlostravels.ui.connection.behind
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val ADDRESS = "https://carlos.example.org"

/** Two groups on one phone, with a fake Drive of several accounts and the real server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GroupsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val drive = FakeDrive()
    private lateinit var server: GoServer
    private lateinit var proxy: TlsProxy
    private val phones = mutableListOf<Phone>()
    private val chosen = mutableMapOf<Phone, String>()

    private val family = Group("44444444-4444-4444-8444-444444444444", "Los Pruebas")
    private val friends = Group("55555555-5555-4555-8555-555555555555", "Pandilla", GroupKind.FRIENDS)
    private val ours = "66666666-6666-4666-8666-666666666666"
    private val theirs = "77777777-7777-4777-8777-777777777777"

    @Before
    fun start() {
        server = GoServer(folder.root)
        proxy = TlsProxy(server.port)
    }

    @After
    fun stop() {
        phones.forEach { it.close() }
        drive.close()
        if (::proxy.isInitialized) proxy.close()
        if (::server.isInitialized) server.close()
    }

    private fun phone(name: String): Phone {
        val phone = Phone(
            name, folder.root, proxy.client(syncHttpClient()), { proxy.url.toHttpUrl() }, driveBase = drive.url,
        ).also(phones::add)
        phone.accounts = { account ->
            object : TokenProvider {
                override suspend fun token() = drive.accountOf(account ?: chosen.getValue(phone))

                override suspend fun invalidate(token: String) = Unit
            }
        }
        return phone
    }

    private fun account(group: Group) = "${group.name.take(3).lowercase()}@example.org"

    private enum class By { DRIVE, SERVER }

    /** The first phone of a group: creates it and connects it. */
    private suspend fun Phone.create(group: Group, by: By) {
        settings.saveGroup(group)
        if (by == By.DRIVE) {
            chosen[this] = account(group)
            connections.of(group.id).connectDrive(group)
        } else {
            connections.of(group.id).connectServer(ADDRESS, server.bootstrapCode())
        }
    }

    /** Another phone joins with an invitation of [inviter]. */
    private suspend fun Phone.join(group: Group, by: By, inviter: Phone) {
        if (by == By.DRIVE) {
            val link = Invitation.https(group, drive = true)
            val invited = (Invitation.parse(link) as Invitation.Result.Ok).family
            assertEquals(group, invited)
            chosen[this] = account(group)
            settings.saveGroup(invited)
            connections.of(group.id).connectDrive(invited)
        } else {
            val (link, _) = inviter.connections.of(group.id).invite()
            val invitation = Invitation.parse(link) as Invitation.Result.Ok
            val target = checkNotNull(invitation.server)
            connections.of(group.id).connectServer(target.url, target.code, invitation.family)
        }
    }

    private suspend fun Phone.syncOk() {
        connections.sync()
        for (group in settings.groups.value) {
            val problem = connections.of(group.id).state.value.problem
            assertNull("$name ${group.name}: $problem", problem)
        }
    }

    private suspend fun settle(vararg all: Phone) = repeat(2) { all.forEach { it.syncOk() } }

    private suspend fun Phone.fill(trip: String, group: Group, mark: String) {
        trip(trip, group.id)
        note(uuid("$mark-note"), "nota $mark", trip)
        category(uuid("$mark-category"), "Secreto $mark", trip)
        photo(uuid("$mark-photo"), trip = trip)
    }

    /** Nothing of the other group, in the database, in the files or in the text of anything. */
    private suspend fun Phone.holdsOnly(trip: String, mark: String, other: String) {
        assertEquals(name, listOf(trip), repository.knownTripIds())
        val picture = picture()
        assertTrue(picture, "nota $mark" in picture && "Secreto $mark" in picture)
        assertFalse(picture, "nota $other" in picture || "Secreto $other" in picture)
        assertFalse(images.file(uuid("$other-photo")).exists())
        assertFalse(images.originalFile(uuid("$other-photo"), "jpg").exists())
    }

    private suspend fun isolation(first: By, second: By) {
        val a = phone("a")
        a.create(family, first)
        a.create(friends, second)
        a.fill(ours, family, "familia")
        a.fill(theirs, friends, "amigos")
        a.syncOk()
        val b = phone("b")
        b.join(family, first, a)
        val c = phone("c")
        c.join(friends, second, a)
        settle(a, b, c)
        b.holdsOnly(ours, "familia", "amigos")
        c.holdsOnly(theirs, "amigos", "familia")
        assertEquals(family.id, b.settings.groupOf(ours))
        assertEquals(friends.id, c.settings.groupOf(theirs))

        // Both ways, each through its own.
        b.note(uuid("back"), "vuelta familia", ours)
        c.note(uuid("back2"), "vuelta amigos", theirs)
        settle(b, c, a)
        assertTrue("vuelta familia" in a.picture() && "vuelta amigos" in a.picture())
        assertFalse("vuelta amigos" in b.picture())
        assertFalse("vuelta familia" in c.picture())
        for (group in listOf(family, friends)) {
            assertEquals(0, a.connections.of(group.id).state.value.pending)
        }
    }

    @Test
    fun `two groups in two accounts of Drive share nothing`() = runBlocking {
        isolation(By.DRIVE, By.DRIVE)
        val a = phones.first()
        assertEquals("los@example.org", a.connections.of(family.id).store.account)
        assertEquals("pan@example.org", a.connections.of(friends.id).store.account)
        for (file in drive.files.values) {
            val everything = file.properties.toString() + file.name + file.content.decodeToString()
            val foreign = if (file.owner == "los@example.org") {
                listOf(theirs, friends.id, "amigos")
            } else {
                listOf(ours, family.id, "familia")
            }
            foreign.forEach { assertFalse("${file.owner} ${file.name} $it", it in everything) }
        }
    }

    @Test
    fun `two groups on one server share nothing`() = runBlocking { isolation(By.SERVER, By.SERVER) }

    @Test
    fun `one group on Drive and another on a server share nothing`() = runBlocking { isolation(By.DRIVE, By.SERVER) }

    @Test
    fun `a group cannot change what belongs to another, whatever it knows`() = runBlocking {
        val a = phone("a")
        a.create(family, By.SERVER)
        a.create(friends, By.SERVER)
        a.fill(ours, family, "familia")
        a.fill(theirs, friends, "amigos")
        a.syncOk()
        val c = phone("c")
        c.join(friends, By.SERVER, a)
        c.syncOk()
        val before = a.state(ours).toString()

        // A trip of the family by its identifier, and a note of the family inside their own trip.
        c.settings.setTripGroup(ours, friends.id)
        c.repository.put(EntityType.TRIP, ours, ours, Trip("Robado", "2026-10-09", "2026-10-12", "EUR"))
        c.repository.put(EntityType.MEMBER, ours, "intruso", Member("Intruso", "#0B5D53"))
        c.repository.put(EntityType.NOTE, theirs, uuid("familia-note"), Note("m1", "cambiada", 1, "2026-10-09"))
        // And a photo of their trip that names a picture of the family's.
        c.repository.put(
            EntityType.PHOTO, theirs, "cebo", Photo(uuid("familia-photo"), "m1", 1, "2026-10-09", width = 1, height = 1),
        )
        c.syncOk()
        a.syncOk()
        a.syncOk()

        assertEquals(before, a.state(ours).toString())
        assertEquals("nota familia", a.state(ours)!!.notes.single().value.text)
        assertFalse(a.state(theirs)!!.notes.any { it.value.text == "cambiada" })
        assertEquals(family.id, a.settings.groupOf(ours))
        // The family's picture was not sent to the friends.
        c.syncOk()
        assertFalse(c.images.file(uuid("familia-photo")).exists())
    }

    @Test
    fun `a group that fails does not stop the other, and the wifi may not go yet`() = runBlocking {
        val a = phone("a")
        a.create(family, By.SERVER)
        a.create(friends, By.DRIVE)
        a.fill(ours, family, "familia")
        a.fill(theirs, friends, "amigos")
        proxy.down = true
        a.connections.sync()
        assertEquals(Problem.UNREACHABLE, a.connections.of(family.id).state.value.problem)
        assertNull(a.connections.of(friends.id).state.value.problem)
        assertEquals(0, a.connections.of(friends.id).state.value.pending)
        val overview = withTimeout(5_000) {
            a.connections.overview.first { list -> list.size == 2 && list[0].state.problem != null && list[1].state.lastSync != null }
        }
        val worst = checkNotNull(behind(overview))
        assertEquals(family.id, worst.group.id)
        assertNotEquals(Answer.DONE, answer(worst.state, worst.progress))

        proxy.down = false
        a.syncOk()
        val after = withTimeout(5_000) { a.connections.overview.first { list -> list.all { it.state.pending == 0 && it.state.problem == null } } }
        assertEquals(Answer.DONE, answer(behind(after)!!.state, behind(after)!!.progress))
    }

    @Test
    fun `leaving removes or keeps the trips, and joining again brings them back`() = runBlocking {
        val a = phone("a")
        a.create(family, By.SERVER)
        a.create(friends, By.DRIVE)
        a.fill(ours, family, "familia")
        a.fill(theirs, friends, "amigos")
        val b = phone("b")
        a.syncOk()
        b.join(family, By.SERVER, a)
        val c = phone("c")
        c.join(friends, By.DRIVE, a)
        settle(a, b, c)

        // With something still to upload they cannot be removed.
        a.note(uuid("late"), "sin subir", theirs)
        assertFalse(a.connections.leave(friends.id, removeTrips = true))
        assertEquals(1, a.connections.unsent(friends.id).changes)
        assertEquals(2, a.settings.groups.value.size)
        a.syncOk()
        assertTrue(a.connections.leave(friends.id, removeTrips = true))
        a.holdsOnly(ours, "familia", "amigos")
        assertEquals(listOf(family), a.settings.groups.value)
        assertNull(a.secrets.read(tokenName(friends.id)))
        assertNull(a.settings.groupOf(theirs))
        // Nothing was deleted anywhere else.
        c.syncOk()
        assertTrue("sin subir" in c.picture())

        a.join(friends, By.DRIVE, c)
        a.syncOk()
        assertTrue("sin subir" in a.picture() && "Secreto amigos" in a.picture())
        assertTrue(a.images.file(uuid("amigos-photo")).exists())
        assertEquals(friends.id, a.settings.groupOf(theirs))

        // Kept: still here, shared with nobody, and nowhere else to go.
        assertTrue(a.connections.leave(family.id, removeTrips = false))
        assertNull(a.settings.groupOf(ours))
        assertNull(a.secrets.read(tokenName(family.id)))
        a.connections.moveTrip(ours, friends.id)
        assertNull(a.settings.groupOf(ours))
        a.note(uuid("alone"), "a solas", ours)
        a.syncOk()
        c.syncOk()
        assertFalse("a solas" in c.picture())
        assertTrue(Kind.DRIVE == a.connections.of(friends.id).store.kind)

        a.join(family, By.SERVER, b)
        assertEquals(family.id, a.settings.groupOf(ours))
        settle(a, b)
        assertTrue("a solas" in b.picture())
    }

    @Test
    fun `a trip without a group is moved into one once`() = runBlocking {
        val a = phone("a")
        a.fill(ours, family, "familia").also { }
        a.settings.dropGroup(family.id, listOf(ours), removed = false)
        a.create(friends, By.SERVER)
        val loose = "88888888-8888-4888-8888-888888888888"
        a.trip(loose, group = null)
        a.note(uuid("loose"), "nota suelta", loose)
        a.syncOk()
        val b = phone("b")
        b.join(friends, By.SERVER, a)
        b.syncOk()
        assertEquals(emptyList<String>(), b.repository.knownTripIds())

        a.connections.moveTrip(loose, friends.id)
        settle(a, b)
        assertTrue("nota suelta" in b.picture())
        a.create(family, By.SERVER)
        a.connections.moveTrip(loose, family.id)
        assertEquals(friends.id, a.settings.groupOf(loose))
    }

    @Test
    fun `leaving is finished even if its screen goes away`() = runBlocking {
        val a = phone("a")
        a.create(family, By.SERVER)
        a.fill(ours, family, "familia")
        a.syncOk()
        proxy.delayMillis = 200
        val job = launch(kotlinx.coroutines.Dispatchers.Default) { a.connections.leave(family.id, removeTrips = false) }
        kotlinx.coroutines.delay(100)
        job.cancel()
        job.join()
        proxy.delayMillis = 0
        assertEquals(emptyList<Group>(), a.settings.groups.value)
        assertNull(a.secrets.read(tokenName(family.id)))
    }

    @Test
    fun `an account that is not noted is asked for, never replaced by another`() = runBlocking {
        val a = phone("a")
        a.create(friends, By.DRIVE)
        a.accounts = { account ->
            object : TokenProvider {
                override suspend fun token(): String {
                    if (account != "pan@example.org") return drive.accountOf("otra@example.org")
                    throw SyncException(Problem.SIGN_IN_NEEDED)
                }

                override suspend fun invalidate(token: String) = Unit
            }
        }
        a.trip(ours, friends.id)
        a.connections.sync()
        assertEquals(Problem.SIGN_IN_NEEDED, a.connections.of(friends.id).state.value.problem)
        assertTrue(drive.files.values.none { it.owner == "otra@example.org" })
    }

    @Test
    fun `a sign-in with another account never receives what is the group's`() = runBlocking {
        val a = phone("a")
        a.create(family, By.DRIVE)
        a.create(friends, By.DRIVE)
        a.fill(theirs, friends, "amigos")
        a.syncOk()
        val connection = a.connections.of(friends.id)
        fun offer(email: String) = connection.offer(
            object : TokenProvider {
                override suspend fun token() = drive.accountOf(email)

                override suspend fun invalidate(token: String) = Unit
            },
        )

        // A run between choosing the account and it being taken.
        offer(account(family))
        a.note(uuid("mid"), "nota a medias", theirs)
        a.syncOk()
        assertTrue(drive.files.values.none { it.owner == account(family) && friends.id in it.properties.toString() })

        // Neither renewing nor going through the wizard again changes the account.
        assertEquals(Problem.OTHER_ACCOUNT, problem { connection.renew() })
        offer(account(family))
        assertEquals(Problem.OTHER_ACCOUNT, problem { connection.connectDrive(friends) })
        assertEquals(account(friends), connection.store.account)
        offer(account(friends).uppercase().replace("@EXAMPLE.ORG", "@example.org"))
        connection.renew()
        assertEquals(account(friends), connection.store.account)

        // Not even if Google itself gave another one in the background.
        val before = drive.files.size
        val honest = a.accounts
        a.accounts = { _ -> honest(account(family)) }
        a.note(uuid("late"), "nota tarde", theirs)
        connection.sync()
        assertEquals(Problem.OTHER_ACCOUNT, connection.state.value.problem)
        assertEquals(before, drive.files.size)
        a.accounts = honest
        a.syncOk()
        assertEquals(before + 1, drive.files.size)

        // On purpose: by stopping first.
        connection.disconnect()
        offer("nueva@example.org")
        connection.connectDrive(friends)
        a.syncOk()
        assertTrue(drive.files.values.any { it.owner == "nueva@example.org" && "nota tarde" in it.content.decodeToString() })
    }

    private suspend fun problem(block: suspend () -> Unit): Problem? = try {
        block()
        null
    } catch (e: SyncException) {
        e.problem
    }

    @Test
    fun `originals of one group make way for a change in another and go on later`() = runBlocking {
        val a = phone("a")
        a.create(friends, By.DRIVE)
        a.trip(theirs, friends.id)
        a.photo(uuid("large"), originalBytes = 12_000_000, trip = theirs)
        val uploading = CompletableDeferred<Unit>()
        val connecting = CountDownLatch(1)
        drive.onPiece = {
            uploading.complete(Unit)
            connecting.await(5, TimeUnit.SECONDS)
        }
        val job = launch(Dispatchers.Default) { a.connections.sync() }
        uploading.await()
        a.settings.saveGroup(family)
        val leaving = async(Dispatchers.Default) { a.connections.unsent(friends.id) }
        kotlinx.coroutines.delay(300)
        val asked = a.scheduler.changes
        connecting.countDown()
        assertEquals(1, leaving.await().originals)
        job.join()
        assertNull(a.connections.of(friends.id).state.value.problem)
        assertTrue(a.scheduler.changes > asked)
        a.syncOk()
        assertTrue(a.connections.unsent(friends.id).nothing)
    }

    @Test
    fun `an installation of the version before opens with its family as the first group`() = runBlocking {
        val a = phone("a")
        a.create(family, By.SERVER)
        a.fill(ours, family, "familia")
        a.syncOk()
        // Rewrites what is stored the way 0.2.0 kept it.
        val token = checkNotNull(a.secrets.read(tokenName(family.id)))
        a.secrets.write(tokenName(family.id), null)
        a.secrets.write("serverToken", token)
        a.context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit(commit = true) {
            remove("groups").remove("groupOf:$ours")
            putString("familyId", family.id).putString("familyName", family.name)
        }
        a.context.getSharedPreferences("connection-${family.id}", Context.MODE_PRIVATE).edit(commit = true) { clear() }
        a.context.getSharedPreferences("connection", Context.MODE_PRIVATE).edit(commit = true) {
            putString("kind", "SERVER").putString("server", ADDRESS).putString("familyId", family.id)
            putBoolean("originalsOnWifiOnly", false).putString("iosClient:${family.id}", "1-a.apps.googleusercontent.com")
        }
        a.repository.eraseMeta("${family.id}/")

        a.restart()
        assertEquals(listOf(family), a.settings.groups.value)
        a.connections.ready()
        assertEquals(family.id, a.settings.groupOf(ours))
        assertEquals(Kind.SERVER, a.connection.store.kind)
        assertFalse(a.connection.store.wifiOnly)
        assertEquals("1-a.apps.googleusercontent.com", a.connection.state.value.iosClientId)
        assertNull(a.secrets.read("serverToken"))
        a.note(uuid("new"), "tras actualizar", ours)
        a.syncOk()
        val b = phone("b")
        b.join(family, By.SERVER, a)
        b.syncOk()
        assertTrue("tras actualizar" in b.picture() && "nota familia" in b.picture())
    }
}
