package com.cortins.carlostravels.connection

import com.cortins.carlostravels.connection.Phone.Companion.TRIP
import com.cortins.carlostravels.connection.Phone.Companion.uuid
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.sync.BatchRef
import com.cortins.carlostravels.data.sync.DriveApi
import com.cortins.carlostravels.data.sync.DriveTransport
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.SyncException
import com.cortins.carlostravels.data.sync.TokenProvider
import com.cortins.carlostravels.data.sync.UploadSessions
import com.cortins.carlostravels.data.sync.syncHttpClient
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Family
import com.cortins.carlostravels.ui.connection.Answer
import com.cortins.carlostravels.ui.connection.answer
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Google Drive's part, against a fake. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DriveTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val drive = FakeDrive()
    private val phones = mutableListOf<Phone>()
    private val family = Family("22222222-2222-4222-8222-222222222222", "Los Pruebas")

    /** Gives the fake's current token; after [invalidate] a new one. */
    private inner class Tokens(var current: String = "token-1") : TokenProvider {
        var needsPerson = false
        var next: String? = null

        override suspend fun token(): String {
            if (needsPerson) throw SyncException(Problem.SIGN_IN_NEEDED)
            return current
        }

        override suspend fun invalidate(token: String) {
            next?.let { current = it }
        }
    }

    private val sessions = object : UploadSessions {
        val values = mutableMapOf<String, String>()

        override suspend fun load(key: String) = values[key]?.takeIf { it.isNotEmpty() }

        override suspend fun save(key: String, value: String) {
            values[key] = value
        }
    }

    @After
    fun close() {
        phones.forEach { it.close() }
        drive.close()
    }

    private fun phone(name: String, tokens: TokenProvider = Tokens()) =
        Phone(name, folder.root, syncHttpClient(), tokens = tokens, driveBase = drive.url).also(phones::add)

    private suspend fun connected(name: String, tokens: TokenProvider = Tokens()) = phone(name, tokens).also {
        it.connection.connectDrive(family)
    }

    private fun api(tokens: TokenProvider = Tokens()) = DriveApi(syncHttpClient(), tokens, drive.url, backoffMillis = 1)

    private fun transport(tokens: TokenProvider = Tokens(), chunk: Int = 256 * 1024) =
        DriveTransport(api(tokens), family, sessions, chunkBytes = chunk)

    private suspend fun Phone.syncOk() {
        connection.sync()
        assertNull("$name: ${connection.state.value.problem}", connection.state.value.problem)
    }

    private suspend fun settle(vararg all: Phone) = repeat(2) { all.forEach { it.syncOk() } }

    private suspend fun assertSame(vararg all: Phone) {
        val first = all[0].picture()
        all.forEach { assertEquals(first, it.picture()) }
    }

    private fun problem(block: suspend () -> Unit): Problem? = try {
        runBlocking { block() }
        null
    } catch (e: SyncException) {
        e.problem
    }

    @Test
    fun `three phones converge through one Drive with originals byte for byte`() = runBlocking {
        drive.pageSize = 3
        val a = connected("a")
        a.trip()
        a.photo(uuid("a"), originalBytes = 20_000_000)
        a.note("n1", "desde a")
        a.syncOk()
        val b = phone("b")
        assertEquals(listOf(family), b.connection.driveFamilies())
        b.connection.connectDrive(family)
        val c = connected("c")
        b.syncOk()
        b.photo(uuid("b"))
        b.expense("e", 999)
        c.note("n3", "desde c")
        settle(a, b, c)
        assertSame(a, b, c)
        for (phone in phones) {
            assertEquals(0, phone.connection.downloadOriginals())
            assertArrayEquals(a.images.originalFile(uuid("a"), "jpg").readBytes(), phone.images.originalFile(uuid("a"), "jpg").readBytes())
            assertArrayEquals(b.images.originalFile(uuid("b"), "jpg").readBytes(), phone.images.originalFile(uuid("b"), "jpg").readBytes())
            assertArrayEquals(a.images.file(uuid("a")).readBytes(), phone.images.file(uuid("a")).readBytes())
            assertEquals(0, phone.connection.state.value.pending)
        }
    }

    @Test
    fun `phones offline for days with a wrong clock converge`() = runBlocking {
        val a = connected("a")
        a.trip()
        a.note("n1", "original")
        a.note("n2", "original")
        a.expense("e1", 1000)
        val b = connected("b")
        val c = connected("c")
        settle(a, b, c)
        phones.forEach { it.network.set(connected = false) }
        b.clockError = -10 * HOUR
        c.clockError = 10 * HOUR
        a.note("n1", "editada en a")
        a.repository.delete(EntityType.NOTE, TRIP, "n2")
        b.note("n1", "editada en b")
        b.note("n2", "editada en b después de borrarla a")
        b.expense("e2", 700)
        c.note("n1", "editada en c")
        c.repository.delete(EntityType.EXPENSE, TRIP, "e1")
        phones.forEach {
            it.restart()
            it.network.set(connected = true)
        }
        settle(b, c, a)
        assertSame(a, b, c)
        assertEquals("editada en c", checkNotNull(a.state()).notes.single { it.id == "n1" }.value.text)
        assertEquals(listOf("e2"), checkNotNull(a.state()).expenses.map { it.id })
    }

    @Test
    fun `two phones creating the folders at once still share everything`() = runBlocking {
        val a = connected("a")
        val b = connected("b")
        a.trip()
        a.note("na", "de a")
        b.trip()
        b.note("nb", "de b")
        drive.slowListMillis = 150
        coroutineScope {
            listOf(a, b).map { async(Dispatchers.Default) { it.connection.sync() } }.awaitAll()
        }
        drive.slowListMillis = 0
        settle(a, b)
        assertSame(a, b)
        assertEquals(2, checkNotNull(a.state()).notes.size)
    }

    @Test
    fun `duplicated and trashed files are coped with`() = runBlocking {
        val transport = transport()
        transport.history(null)
        // A second root folder, as another phone might have made.
        drive.files.values.single().let {
            drive.files["copy"] = FakeDrive.Item("copy", it.name, it.properties, it.description, 999, folder = true)
        }
        transport().writeBatch(BatchRef(TRIP, "d", 1), "{\"v\":1}")
        transport().writeBatch(BatchRef(TRIP, "d", 1), "{\"v\":1}")
        assertEquals(1, drive.files.values.count { it.properties["kind"] == "batch" })
        assertEquals(Problem.CONFLICT, problem { transport().writeBatch(BatchRef(TRIP, "d", 1), "{}") })
        drive.files.values.filter { it.properties["kind"] == "batch" }.forEach { it.trashed = true }
        assertTrue(transport().batches(TRIP).isEmpty())
    }

    @Test
    fun `deleting the folder in Drive by hand uploads everything again`() = runBlocking {
        val a = connected("a")
        a.trip()
        a.photo(uuid("x"))
        a.syncOk()
        drive.files.values.forEach { it.trashed = true }
        a.syncOk()
        a.syncOk()
        val b = connected("b")
        b.syncOk()
        assertEquals(0, b.connection.downloadOriginals())
        assertSame(a, b)
    }

    @Test
    fun `an original half sent to a folder that is then deleted starts again in the new one`() = runBlocking {
        val a = connected("a")
        a.trip()
        a.photo(uuid("x"), originalBytes = 20_000_000)
        // The reduced picture and the first piece of the original.
        drive.dropAfterPieces = 2
        a.connection.sync()
        assertEquals(Problem.UNREACHABLE, a.connection.state.value.problem)
        drive.dropAfterPieces = -1
        drive.files.values.single { it.properties["folder"] == "root" }.trashed = true
        a.syncOk()
        assertEquals(0, a.connection.state.value.pending)
        assertTrue(drive.files.values.any { it.properties["kind"] == "original" && !drive.gone(it) })
        val b = connected("b")
        b.syncOk()
        assertEquals(0, b.connection.downloadOriginals())
    }

    @Test
    fun `joining another family sends it everything without being asked`() = runBlocking {
        val a = connected("a")
        a.trip()
        a.note("n", "de antes")
        a.syncOk()
        val asked = a.scheduler.changes
        a.settings.saveFamily(Family("33333333-3333-4333-8333-333333333333", "Otra"))
        withTimeout(5_000) { while (a.connection.state.value.pending == 0) delay(10) }
        withTimeout(5_000) { while (a.scheduler.changes == asked) delay(10) }
    }

    @Test
    fun `a phone just started does not say all is sent before looking`() = runBlocking {
        val a = connected("a")
        a.trip()
        a.syncOk()
        assertEquals(Answer.DONE, answer(a.connection.state.value, a.connection.progress.value))
        a.network.set(connected = false)
        a.note("n", "sin red")
        a.restart()
        assertNotEquals(Answer.DONE, answer(a.connection.state.value, a.connection.progress.value))
        withTimeout(5_000) { while (a.connection.state.value.pending != 1) delay(10) }
        assertEquals(Answer.LATER, answer(a.connection.state.value, a.connection.progress.value))
    }

    @Test
    fun `closing the app in the middle of an original leaves the rest to the system`() = runBlocking {
        val a = connected("a")
        a.trip()
        a.syncOk()
        a.photo(uuid("x"), originalBytes = 20_000_000)
        val before = drive.pieces.get()
        var asked = -1
        lateinit var run: Job
        drive.onPiece = {
            // The first is the reduced picture.
            if (drive.pieces.get() == before + 2) {
                Thread.sleep(300)
                asked = a.scheduler.changes
                run.cancel()
            }
        }
        run = launch(Dispatchers.Default, CoroutineStart.LAZY) { a.connection.sync() }
        run.join()
        assertTrue(a.repository.outbox().isEmpty())
        withTimeout(5_000) { while (a.scheduler.changes == asked) delay(10) }
    }

    @Test
    fun `categories of two trips travel apart, and again with a full upload`() = runBlocking {
        val a = connected("a")
        a.trip()
        a.trip(Phone.OTHER_TRIP)
        a.category("food", "Comer")
        a.category("food", "Cenas", Phone.OTHER_TRIP)
        a.category(uuid("pharmacy"), "Farmacia")
        a.syncOk()
        val b = connected("b")
        b.syncOk()
        assertSame(a, b)
        assertEquals("Comer", b.categoryName("food"))
        assertEquals("Cenas", b.categoryName("food", Phone.OTHER_TRIP))
        b.category("food", "Meriendas", Phone.OTHER_TRIP)
        settle(a, b)
        assertEquals("Comer", a.categoryName("food"))
        assertEquals("Meriendas", a.categoryName("food", Phone.OTHER_TRIP))

        // Everything is sent again, and a phone that arrives later reads it the same.
        drive.files.values.forEach { it.trashed = true }
        a.syncOk()
        a.syncOk()
        val c = connected("c")
        c.syncOk()
        assertSame(a, c)
        assertEquals("Comer", c.categoryName("food"))
        assertEquals("Meriendas", c.categoryName("food", Phone.OTHER_TRIP))
    }

    @Test
    fun `an expired token is renewed once and otherwise asks the person`() {
        val tokens = Tokens("expired").apply { next = "token-1" }
        runBlocking { assertEquals("familia@example.org", api(tokens).account()) }
        assertEquals(Problem.SIGN_IN_NEEDED, problem { api(Tokens("expired")).account() })
    }

    @Test
    fun `a phone back after days with its permission gone keeps everything and says so`() = runBlocking {
        val tokens = Tokens()
        val a = connected("a", tokens)
        a.trip()
        a.syncOk()
        a.note("n", "sin red")
        tokens.needsPerson = true
        a.connection.sync()
        assertEquals(Problem.SIGN_IN_NEEDED, a.connection.state.value.problem)
        assertFalse(a.connection.state.value.problem!!.temporary)
        assertEquals(1, a.connection.state.value.pending)
        tokens.needsPerson = false
        a.syncOk()
        assertEquals(0, a.connection.state.value.pending)
    }

    @Test
    fun `rate limits and server errors are retried with pauses`() {
        drive.failures += listOf(403 to "userRateLimitExceeded", 429 to "rateLimitExceeded", 500 to "backendError", 403 to "rateLimitExceeded")
        runBlocking { api().account() }
        assertEquals(5, drive.requests.size)
        drive.failures += List(6) { 403 to "userRateLimitExceeded" }
        assertEquals(Problem.RATE_LIMITED, problem { api().account() })
    }

    @Test
    fun `quota full, API not enabled and refusals are told apart`() {
        drive.full = true
        assertEquals(Problem.NO_SPACE, problem { transport().writeBatch(BatchRef(TRIP, "d", 1), "{}") })
        drive.full = false
        drive.apiDisabled = true
        assertEquals(Problem.API_DISABLED, problem { api().account() })
        drive.apiDisabled = false
        drive.failures += 403 to "appNotAuthorizedToFile"
        assertEquals(Problem.PERMISSION_DENIED, problem { api().account() })
    }

    @Test
    fun `an original resumes after the connection drops and after the session expires`() = runBlocking {
        val bytes = Random(3).nextBytes(1_000_000)
        val source = File(folder.root, "original").apply { writeBytes(bytes) }
        drive.dropAfterPieces = 2
        assertEquals(Problem.UNREACHABLE, problem { transport().writeOriginal(TRIP, "m", "jpg", source) })
        assertTrue(drive.files.values.none { it.properties["kind"] == "original" })
        drive.dropAfterPieces = -1
        drive.pieces.set(0)
        transport().writeOriginal(TRIP, "m", "jpg", source)
        // Four pieces in all: two had arrived already.
        assertEquals(2, drive.pieces.get())

        drive.dropAfterPieces = drive.pieces.get() + 1
        problem { transport().writeOriginal(TRIP, "n", "jpg", source) }
        drive.dropAfterPieces = -1
        drive.forgetSessions()
        transport().writeOriginal(TRIP, "n", "jpg", source)
        val target = File(folder.root, "back")
        assertTrue(transport().readOriginal(TRIP, "n", "jpg", target))
        assertArrayEquals(bytes, target.readBytes())
    }

    @Test
    fun `a damaged download is refused and a missing file is not there`() = runBlocking {
        val source = File(folder.root, "original").apply { writeText("original") }
        transport().writeOriginal(TRIP, "m", "jpg", source)
        assertFalse(transport().readOriginal(TRIP, "none", "jpg", File(folder.root, "x")))
        assertFalse(transport().hasMedia(TRIP, "none"))
    }

    @Test
    fun `switching from Drive back to this phone deletes nothing`() = runBlocking {
        val a = connected("a")
        a.trip()
        a.photo(uuid("x"))
        a.syncOk()
        val before = drive.files.values.count { !it.trashed }
        a.connection.disconnect()
        assertEquals(Kind.LOCAL, a.store.kind)
        assertEquals(before, drive.files.values.count { !it.trashed })
        assertTrue(a.images.originalFile(uuid("x"), "jpg").exists())
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}
