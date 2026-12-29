package com.cortins.carlostravels.connection

import com.cortins.carlostravels.data.sync.Load
import com.cortins.carlostravels.data.sync.SyncProgress
import com.cortins.carlostravels.ui.connection.Answer
import com.cortins.carlostravels.ui.connection.answer
import com.cortins.carlostravels.connection.Phone.Companion.TRIP
import com.cortins.carlostravels.connection.Phone.Companion.uuid
import com.cortins.carlostravels.data.connection.Kind
import com.cortins.carlostravels.data.connection.tokenName
import com.cortins.carlostravels.data.sync.Problem
import com.cortins.carlostravels.data.sync.ServerApi
import com.cortins.carlostravels.data.sync.syncHttpClient
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.Invitation
import com.cortins.carlostravels.domain.Ledger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The app's synchronisation against the real server of server/, over TLS. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ServerEndToEndTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var server: GoServer
    private lateinit var proxy: TlsProxy
    private val phones = mutableListOf<Phone>()

    @Before
    fun start() {
        server = GoServer(folder.root)
        proxy = TlsProxy(server.port)
    }

    @After
    fun stop() {
        phones.forEach { it.close() }
        if (::proxy.isInitialized) proxy.close()
        if (::server.isInitialized) server.close()
    }

    private fun phone(name: String) =
        Phone(name, folder.root, proxy.client(syncHttpClient()), { proxy.url.toHttpUrl() }).also(phones::add)

    /** The first phone creates the family with the code the server printed. */
    private suspend fun first(name: String = "a"): Phone = phone(name).also {
        it.saveFamily(FAMILY)
        it.connection.connectServer(ADDRESS, server.bootstrapCode())
    }

    /** Another phone, invited from [inviter] by QR or link. */
    private suspend fun invited(name: String, inviter: Phone): Phone = phone(name).also {
        val (link, _) = inviter.connection.invite()
        val invitation = Invitation.parse(link) as Invitation.Result.Ok
        val target = checkNotNull(invitation.server)
        assertEquals(ADDRESS, target.url)
        it.connection.connectServer(target.url, target.code, invitation.family)
    }

    private suspend fun Phone.syncOk() {
        connection.sync()
        assertNull("$name: ${connection.state.value.problem}", connection.state.value.problem)
    }

    /** Every phone up and down twice: what one sends, the others get. */
    private suspend fun settle(vararg all: Phone) = repeat(2) { all.forEach { it.syncOk() } }

    private suspend fun assertSame(vararg all: Phone) {
        val pictures = all.map { it.picture() }
        pictures.forEach { assertEquals(pictures[0], it) }
        val balances = all.map { Ledger.balances(checkNotNull(it.state()).expenses.map { e -> e.value }, "EUR") }
        balances.forEach { assertEquals(balances[0], it) }
    }

    private suspend fun events(phone: Phone): List<String> {
        val api = ServerApi(proxy.url.toHttpUrl(), proxy.client(syncHttpClient()), phone.secrets.read(tokenName(phone.family!!.id)))
        val transport = com.cortins.carlostravels.data.sync.ServerTransport(api)
        var cursor = ""
        val ids = mutableListOf<String>()
        do {
            val page = transport.pull(cursor)
            for ((_, content) in page.batches) {
                val batch = com.cortins.carlostravels.domain.EventCodec.decodeBatch(content)
                ids += (batch as com.cortins.carlostravels.domain.BatchDecodeResult.Ok).batch.events.map { it.id }
            }
            cursor = page.cursor
        } while (page.more)
        return ids
    }

    @Test
    fun `three phones converge and originals arrive byte for byte`() = runBlocking {
        val a = first()
        a.trip()
        a.photo(uuid("photo-a"), originalBytes = 9_000_000)
        a.note("n1", "desde a")
        a.expense("e1", 3000)
        a.syncOk()
        val b = invited("b", a)
        val c = invited("c", a)
        b.syncOk()
        b.photo(uuid("photo-b"))
        b.expense("e2", 1234)
        c.syncOk()
        c.note("n3", "desde c")
        settle(a, b, c)
        assertSame(a, b, c)

        // Reduced pictures are already everywhere; originals on demand.
        for (phone in listOf(a, b, c)) {
            assertEquals(0, phone.connection.downloadOriginals())
            for (id in listOf(uuid("photo-a"), uuid("photo-b"))) {
                assertArrayEquals(a.images.file(id).readBytes(), phone.images.file(id).readBytes())
                val source = if (id == uuid("photo-a")) a else b
                assertArrayEquals(
                    source.images.originalFile(id, "jpg").readBytes(),
                    phone.images.originalFile(id, "jpg").readBytes(),
                )
            }
            assertEquals(0, phone.connection.state.value.pending)
        }
        assertTrue(a.connection.state.value.used!! > 9_000_000)
    }

    @Test
    fun `phones offline for days with a wrong clock converge`() = runBlocking {
        val a = first()
        a.trip()
        a.note("n1", "original")
        a.note("n2", "original")
        a.expense("e1", 1000)
        a.syncOk()
        val b = invited("b", a)
        val c = invited("c", a)
        settle(a, b, c)
        val all = listOf(a, b, c)
        all.forEach { it.network.set(connected = false) }
        proxy.down = true

        // b's clock is ten hours behind and c's ten hours ahead.
        b.clockError = -10 * HOUR
        c.clockError = 10 * HOUR
        a.note("n1", "editada en a")
        a.repository.delete(EntityType.NOTE, TRIP, "n2")
        a.expense("e1", 1500)
        b.note("n1", "editada en b con el reloj atrasado")
        b.note("n2", "b la edita después de que a la borre")
        b.expense("e2", 700)
        c.note("n1", "editada en c con el reloj adelantado")
        c.repository.delete(EntityType.EXPENSE, TRIP, "e1")
        c.expense("e3", 250)
        all.forEach {
            it.connection.sync()
            assertEquals(Problem.NO_INTERNET, it.connection.state.value.problem)
            assertTrue(it.connection.state.value.pending > 0)
        }
        val pending = all.map { it.connection.state.value.pending }
        // Days pass; the phones are switched off and on again.
        all.forEach { it.restart() }
        all.zip(pending).forEach { (phone, before) ->
            phone.connection.refresh()
            assertEquals(before, phone.connection.state.value.pending)
        }

        proxy.down = false
        all.forEach { it.network.set(connected = true) }
        b.clockError = -10 * HOUR
        c.clockError = 10 * HOUR
        settle(b, c, a)
        assertSame(a, b, c)
        val state = checkNotNull(a.state())
        // Last writer wins by the clock that stamped it: c, the one ahead.
        assertEquals("editada en c con el reloj adelantado", state.notes.single { it.id == "n1" }.value.text)
        assertEquals(setOf("e2", "e3"), state.expenses.map { it.id }.toSet())
    }

    @Test
    fun `a phone days behind says so, and receives everything once set right`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        val b = invited("b", a)
        b.syncOk()
        a.note("n1", "de hoy")
        a.syncOk()
        b.clockError = -3 * DAY
        b.note("n2", "con la fecha tres días atrasada")
        b.connection.sync()
        assertEquals(Problem.CLOCK, b.connection.state.value.problem)
        assertEquals(0, b.connection.state.value.pending)
        b.clockError = 0
        settle(a, b)
        assertSame(a, b)
        assertEquals(2, checkNotNull(a.state()).notes.size)
    }

    @Test
    fun `changes stamped days ahead wait and are not lost`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        val b = invited("b", a)
        b.syncOk()
        b.clockError = 3 * DAY
        b.note("future", "escrita con el reloj tres días adelantado")
        b.syncOk()
        a.connection.sync()
        assertEquals(Problem.CLOCK, a.connection.state.value.problem)
        assertTrue(checkNotNull(a.state()).notes.isEmpty())
        // The same phone three days later.
        a.clockError = 3 * DAY
        a.syncOk()
        assertEquals("future", checkNotNull(a.state()).notes.single().id)
    }

    @Test
    fun `a cut in the middle of an original resumes where it was, even after the process dies`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        a.photo(uuid("big"), originalBytes = 20_000_000)
        proxy.cutAfter = proxy.received.get() + 11_000_000
        a.connection.sync()
        assertEquals(Problem.UNREACHABLE, a.connection.state.value.problem)
        assertEquals(1, a.connection.state.value.pending)

        a.restart()
        proxy.cutAfter = -1
        proxy.down = false
        val before = proxy.received.get()
        a.syncOk()
        val resent = proxy.received.get() - before
        assertTrue("sent again $resent bytes", resent < 14_000_000)
        assertEquals(0, a.connection.state.value.pending)

        val b = invited("b", a)
        b.syncOk()
        assertEquals(0, b.connection.downloadOriginals())
        assertArrayEquals(
            a.images.originalFile(uuid("big"), "jpg").readBytes(), b.images.originalFile(uuid("big"), "jpg").readBytes(),
        )
        // Nothing was uploaded twice under another name.
        val ids = events(a)
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `a flapping connection ends up with everything once`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        repeat(5) { a.photo(uuid("photo-$it"), originalBytes = 1_500_000) }
        var attempts = 0
        do {
            proxy.down = false
            proxy.cutAfter = proxy.received.get() + 2_200_000
            a.connection.sync()
            attempts++
        } while (a.connection.state.value.problem != null && attempts < 20)
        assertNull(a.connection.state.value.problem)
        assertTrue("needed $attempts attempts", attempts > 1)
        proxy.cutAfter = -1
        proxy.down = false
        val b = invited("b", a)
        b.syncOk()
        assertEquals(0, b.connection.downloadOriginals())
        assertSame(a, b)
        val ids = events(a)
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `leaving wifi pauses the originals and coming back finishes them`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        a.photo(uuid("big"), originalBytes = 20_000_000)
        val start = proxy.received.get()
        // Past the first piece of 8 MiB the phone is on mobile data.
        proxy.onBytes = { if (it - start > 5_000_000) a.network.free = false }
        a.connection.sync()
        proxy.onBytes = {}
        assertNull(a.connection.state.value.problem)
        assertEquals(1, a.connection.state.value.pending)
        assertTrue(a.scheduler.waiting > 0)
        assertTrue(proxy.received.get() - start < 12_000_000)

        a.note("n", "en datos móviles")
        a.syncOk()
        assertEquals(1, a.connection.state.value.pending)

        a.network.free = true
        a.syncOk()
        assertEquals(0, a.connection.state.value.pending)
    }

    private fun CoroutineScope.record(phone: Phone, into: MutableList<SyncProgress>) =
        launch(Dispatchers.Unconfined) { phone.connection.progress.collect { synchronized(into) { into += it } } }

    @Test
    fun `progress follows an upload, keeps what waits for wifi and ends with nothing left`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        assertEquals(Answer.DONE, answer(a.connection.state.value, a.connection.progress.value))
        a.photo(uuid("p"), originalBytes = 1_000_000)
        a.network.free = false
        a.connection.refresh()
        assertEquals(1, a.connection.progress.value.up(Load.PHOTOS).left)

        val seen = mutableListOf<SyncProgress>()
        val watching = record(a, seen)
        a.syncOk()
        assertTrue(seen.any { it.running && it.up(Load.PHOTOS).total == 1 })
        var last = a.connection.progress.value
        assertEquals(false, last.running)
        assertEquals(0, last.up(Load.PHOTOS).left)
        assertEquals(1, last.up(Load.ORIGINALS).left)
        assertEquals(1_000_000L, last.up(Load.ORIGINALS).leftBytes)
        assertEquals(Answer.WAITING_WIFI, answer(a.connection.state.value, last))

        a.network.free = true
        a.syncOk()
        last = a.connection.progress.value
        assertEquals(Answer.DONE, answer(a.connection.state.value, last))
        watching.cancel()

        // Another phone knows photos are coming down only once the news are in.
        val b = invited("b", a)
        val down = mutableListOf<SyncProgress>()
        val watchingB = record(b, down)
        b.syncOk()
        assertTrue(down.any { it.running && it.down(Load.PHOTOS).total == 1 })
        assertEquals(Answer.DONE, answer(b.connection.state.value, b.connection.progress.value))
        watchingB.cancel()
    }

    @Test
    fun `after a cut the bar starts from what the server already has`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        a.photo(uuid("big"), originalBytes = 20_000_000)
        proxy.cutAfter = proxy.received.get() + 11_000_000
        a.connection.sync()
        val cut = a.connection.progress.value
        assertEquals(false, cut.running)
        assertEquals(1, cut.up(Load.ORIGINALS).left)
        assertEquals(Answer.LATER, answer(a.connection.state.value, cut))

        a.restart()
        proxy.cutAfter = -1
        proxy.down = false
        val seen = mutableListOf<SyncProgress>()
        val watching = record(a, seen)
        a.syncOk()
        val first = seen.first { it.running && it.up(Load.ORIGINALS).doneBytes > 0 }
        assertTrue("started at ${first.up(Load.ORIGINALS).doneBytes}", first.up(Load.ORIGINALS).doneBytes >= 8L * 1024 * 1024)
        watching.cancel()
    }

    @Test
    fun `what is added during a run joins its totals`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        a.photo(uuid("big"), originalBytes = 12_000_000)
        val seen = mutableListOf<SyncProgress>()
        val watching = record(a, seen)
        var added = false
        val start = proxy.received.get()
        proxy.onBytes = {
            if (!added && it - start > 4_000_000) {
                added = true
                runBlocking {
                    a.photo(uuid("late"), originalBytes = 1000)
                    a.connection.refresh()
                }
            }
        }
        a.connection.sync()
        proxy.onBytes = {}
        val totals = seen.filter { it.running }.map { it.up(Load.ORIGINALS).total }
        assertEquals(totals.sorted(), totals)
        assertEquals(2, totals.last())
        a.syncOk()
        assertEquals(Answer.DONE, answer(a.connection.state.value, a.connection.progress.value))
        watching.cancel()
    }

    @Test
    fun `a very slow connection is not given up`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        a.photo(uuid("slow"), originalBytes = 1_000_000)
        proxy.delayMillis = 40
        a.syncOk()
        assertEquals(0, a.connection.state.value.pending)
    }

    @Test
    fun `changes made with the app in the background ask the system to send them`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        assertTrue(a.scheduler.started)
        proxy.down = true
        a.network.set(connected = false)
        val before = proxy.received.get()
        a.note("n", "sin red")
        a.expense("e", 100)
        a.repository.delete(EntityType.NOTE, TRIP, "n")
        // Saving needed nothing from the network and left the work for later.
        assertEquals(before, proxy.received.get())
        withTimeout(5_000) { while (a.scheduler.changes == 0) delay(20) }
        a.connection.refresh()
        assertEquals(2, a.connection.state.value.pending)
    }

    @Test
    fun `while the app is open the network coming back is enough`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        proxy.down = true
        a.network.set(connected = false)
        a.note("n", "sin red")
        val watching = launch(Dispatchers.Default) { a.connections.watch() }
        proxy.down = false
        a.network.set(connected = true)
        withTimeout(10_000) {
            do {
                delay(50)
                a.network.set(connected = true)
            } while (a.repository.outbox().isNotEmpty())
        }
        watching.cancel()
    }

    @Test
    fun `a hotel login page is never taken for the server`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        a.note("n", "desde el hotel")
        a.photo(uuid("hotel"))
        proxy.captive = true
        a.connection.sync()
        assertEquals(Problem.NOT_OUR_SERVER, a.connection.state.value.problem)
        assertEquals(Problem.NOT_OUR_SERVER, a.connection.test())
        assertEquals(2, a.connection.state.value.pending)
        proxy.captive = false
        a.syncOk()
        assertEquals(0, a.connection.state.value.pending)
        val b = invited("b", a)
        b.syncOk()
        assertSame(a, b)
    }

    @Test
    fun `a revoked phone keeps its changes and sends them after pairing again`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        val b = invited("b", a)
        b.syncOk()
        a.connection.revoke(b.settings.deviceId)
        assertTrue(a.connection.devices().any { it.deviceId == b.settings.deviceId && it.revokedAt != null })
        b.note("n", "escrita sin acceso")
        b.connection.sync()
        assertEquals(Problem.UNAUTHORIZED, b.connection.state.value.problem)
        assertEquals(1, b.connection.state.value.pending)
        val invitation = Invitation.parse(a.connection.invite().first) as Invitation.Result.Ok
        b.connection.connectServer(ADDRESS, invitation.server!!.code, invitation.family)
        b.syncOk()
        a.syncOk()
        assertSame(a, b)
    }

    @Test
    fun `turning the phone while it pairs does not leave it half connected`() = runBlocking {
        val a = phone("a")
        a.saveFamily(FAMILY)
        lateinit var screen: Job
        a.secrets.onWrite = { screen.cancel() }
        screen = launch(Dispatchers.Default, CoroutineStart.LAZY) {
            a.connection.connectServer(ADDRESS, server.bootstrapCode())
        }
        screen.join()
        assertEquals(Kind.SERVER, a.store.kind)
        assertTrue(a.scheduler.started)
        a.trip()
        a.syncOk()
    }

    @Test
    fun `a used or mistyped code is refused and changes nothing`() = runBlocking {
        val a = first()
        val link = a.connection.invite().first
        val invitation = Invitation.parse(link) as Invitation.Result.Ok
        val b = phone("b")
        b.connection.connectServer(ADDRESS, invitation.server!!.code, invitation.family)
        val c = phone("c")
        val refused = runCatching { c.connection.connectServer(ADDRESS, invitation.server!!.code, invitation.family) }
        assertEquals(Problem.BAD_CODE, c.connection.problemOf(refused.exceptionOrNull()!!))
        assertEquals(Kind.LOCAL, c.store.kind)
        assertNull(c.family)
    }

    @Test
    fun `an old server backup put back receives everything again, originals included`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        val backup = folder.newFolder("backup")
        server.run("backup", backup.path)
        a.note("after", "posterior a la copia")
        a.photo(uuid("after-photo"), originalBytes = 500_000)
        a.syncOk()

        server.stop()
        server.data = folder.newFolder("restored")
        server.run("restore", backup.path)
        server.start()

        a.syncOk()
        assertEquals(0, a.connection.state.value.pending)
        val b = invited("b", a)
        b.syncOk()
        assertEquals(0, b.connection.downloadOriginals())
        assertSame(a, b)
        assertArrayEquals(
            a.images.originalFile(uuid("after-photo"), "jpg").readBytes(),
            b.images.originalFile(uuid("after-photo"), "jpg").readBytes(),
        )
    }

    @Test
    fun `after reset cursors the phones read and send everything again`() = runBlocking {
        val a = first()
        a.trip()
        a.syncOk()
        val b = invited("b", a)
        b.syncOk()
        a.note("n", "antes del reinicio de cursores")
        a.syncOk()
        server.run("reset-cursors")
        settle(a, b)
        assertSame(a, b)
    }

    @Test
    fun `categories of two trips travel apart, and again with a full upload`() = runBlocking {
        val a = first()
        a.trip()
        a.trip(Phone.OTHER_TRIP)
        a.category("food", "Comer")
        a.category("food", "Cenas", Phone.OTHER_TRIP)
        a.category(uuid("pharmacy"), "Farmacia")
        a.syncOk()
        val b = invited("b", a)
        b.syncOk()
        assertSame(a, b)
        assertEquals("Comer", b.categoryName("food"))
        assertEquals("Cenas", b.categoryName("food", Phone.OTHER_TRIP))
        b.category("food", "Meriendas", Phone.OTHER_TRIP)
        settle(a, b)
        assertEquals("Comer", a.categoryName("food"))
        assertEquals("Meriendas", a.categoryName("food", Phone.OTHER_TRIP))

        // Everything is sent again, and a phone that arrives later reads it the same.
        a.repository.requeue(a.repository.knownTripIds())
        a.syncOk()
        val c = invited("c", a)
        c.syncOk()
        assertSame(a, c)
        assertEquals("Comer", c.categoryName("food"))
        assertEquals("Meriendas", c.categoryName("food", Phone.OTHER_TRIP))
    }

    @Test
    fun `a batch is never larger than the server takes`() = runBlocking {
        val a = first()
        a.trip()
        val long = "x".repeat(100_000)
        repeat(120) { a.note("n$it", long) }
        a.syncOk()
        assertEquals(0, a.connection.state.value.pending)
        val b = invited("b", a)
        b.syncOk()
        assertEquals(120, checkNotNull(b.state()).notes.size)
    }

    @Test
    fun `the app does not accept a certificate it does not know`() = runBlocking {
        val a = Phone("strict", folder.root, syncHttpClient(), { proxy.url.toHttpUrl() }).also(phones::add)
        a.saveFamily(FAMILY)
        val refused = runCatching { a.connection.connectServer(ADDRESS, server.bootstrapCode()) }
        assertEquals(Problem.BAD_CERTIFICATE, a.connection.problemOf(refused.exceptionOrNull()!!))
        assertEquals(Kind.LOCAL, a.store.kind)
    }

    private companion object {
        val FAMILY = Group("22222222-2222-4222-8222-222222222222", "Los Pruebas")

        /** What phones store; the test sends it to the local proxy. */
        const val ADDRESS = "https://casa.midominio.es"
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
    }
}
