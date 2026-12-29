package com.cortins.carlostravels.data

import com.cortins.carlostravels.data.sync.BatchRef
import com.cortins.carlostravels.data.sync.SyncEngine
import com.cortins.carlostravels.data.sync.SyncTransport
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.PendingReceipt
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Receipt
import com.cortins.carlostravels.domain.ReceiptReading
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A mailbox that can fail the way a network does. */
private class Flaky(val inner: InMemoryTransport) : SyncTransport by inner {
    var truncate: (BatchRef) -> Boolean = { false }
    var failRead: (BatchRef) -> Boolean = { false }
    var failWrite = false

    /** The batch arrives but the answer is lost. */
    var loseAnswer = false
    var cutMediaDownload = false

    override suspend fun readBatch(ref: BatchRef): String {
        if (failRead(ref)) throw IOException("connection lost")
        val text = inner.readBatch(ref)
        return if (truncate(ref)) text.take(text.length / 2) else text
    }

    override suspend fun writeBatch(ref: BatchRef, content: String) {
        if (failWrite) throw IOException("offline")
        inner.writeBatch(ref, content)
        if (loseAnswer) throw IOException("answer lost")
    }

    override suspend fun readMedia(tripId: String, mediaId: String, target: File): Boolean {
        val found = inner.readMedia(tripId, mediaId, target)
        if (found && cutMediaDownload) {
            target.writeBytes(target.readBytes().let { it.copyOf(it.size / 2) })
            throw IOException("cut half way")
        }
        return found
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConvergenceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val databases = mutableListOf<com.cortins.carlostravels.data.db.AppDatabase>()

    private inner class Device(val id: String, val transport: SyncTransport, var skew: Long = 0) {
        var time = 1_800_000_000_000L
        val db = testDatabase().also(databases::add)
        var repository = TripRepository(db, id) { time + skew }
        val media = File(folder.root, "$id-${databases.size}/media")

        suspend fun sync() = SyncEngine(
            repository, transport, { File(media, "$it.jpg") }, { m, e -> File(media, "$m.$e") },
        ).sync()

        fun restart() {
            repository = TripRepository(db, id) { time + skew }
        }

        suspend fun state(): TripState = repository.tripStateNow("t")!!
        suspend fun row(entity: String, entityId: String) = db.dao().entity(entity, entityId)
        suspend fun note(id: String, text: String) =
            repository.put(EntityType.NOTE, "t", id, Note("m", text, 1, "2026-10-09"))
    }

    @After
    fun close() = databases.forEach { it.close() }

    private val trip = Trip("Viaje", "2026-10-09", "2026-10-12", "EUR")
    private val kinds = listOf(EntityType.NOTE, EntityType.EXPENSE, EntityType.RECEIPT)

    private suspend fun Device.put(entity: String, id: String, value: Int) = when (entity) {
        EntityType.NOTE -> note(id, "v$value")
        EntityType.EXPENSE -> repository.put(
            entity, "t", id,
            Expense("a", "a", "v$value", value + 1L, "EUR", "1", "other", "2026-10-09", listOf("a", "b")),
        )
        else -> repository.put(entity, "t", id, Receipt("media-$id", "a", value.toLong(), "2026-10-09"))
    }

    @Test
    fun `three devices with wrong clocks converge whatever happens to the batches`() = runBlocking {
        for (seed in 0 until 25) {
            val random = Random(seed)
            val mailbox = InMemoryTransport()
            val flaky = Flaky(mailbox)
            val hour = 3_600_000L
            val devices = listOf(
                Device("a$seed", flaky), Device("b$seed", flaky, -3 * hour), Device("c$seed", flaky, 5 * hour),
            )
            devices[0].repository.put(EntityType.TRIP, "t", "t", trip)
            devices.forEach { it.sync() }
            var copies = 1_000L

            repeat(70) { step ->
                val device = devices.random(random)
                val message = "seed=$seed step=$step device=${device.id}"
                device.time += random.nextLong(0, 5_000)
                when (random.nextInt(10)) {
                    0, 1, 2, 3, 4 -> {
                        val entity = kinds.random(random)
                        val id = "$entity-${random.nextInt(3)}"
                        val before = device.row(entity, id)?.hlc
                        if (random.nextInt(4) == 0) device.repository.delete(entity, "t", id) else device.put(entity, id, step)
                        // Whatever its clock says, an edit beats everything this phone has already seen.
                        val after = device.row(entity, id)!!.hlc
                        assertTrue("$message $before !< $after", before == null || after > before)
                    }
                    5 -> device.skew -= random.nextLong(0, 2 * hour)
                    6 -> device.restart()
                    7 -> if (mailbox.batches.isNotEmpty()) {
                        val (ref, content) = mailbox.batches.entries.toList().random(random).toPair()
                        mailbox.batches[BatchRef(ref.tripId, ref.deviceId, copies++)] = content
                    }
                    else -> {
                        mailbox.hidden.clear()
                        mailbox.hidden += mailbox.batches.keys.filter { random.nextInt(3) == 0 }
                        flaky.truncate = { random.nextInt(8) == 0 }
                        device.sync()
                        flaky.truncate = { false }
                    }
                }
            }

            mailbox.hidden.clear()
            repeat(2) { devices.forEach { it.sync() } }
            // A fourth phone that only ever reads the mailbox, newest first.
            val late = Device("late$seed", flaky)
            late.sync()

            for (entity in kinds) {
                for (n in 0 until 3) {
                    val id = "$entity-$n"
                    val rows = (devices + late).map { it.row(entity, id)?.let { r -> Triple(r.hlc, r.deleted, r.data) } }
                    assertEquals("seed=$seed $id $rows", 1, rows.distinct().size)
                }
            }
            val totals = (devices + late).map { it.state().totals }
            assertEquals("seed=$seed totals", 1, totals.distinct().size)
            devices.forEach { assertTrue("seed=$seed", it.repository.outbox().isEmpty()) }
        }
    }

    @Test
    fun `a batch interrupted half way is applied complete later`() = runBlocking {
        val flaky = Flaky(InMemoryTransport())
        val a = Device("a", flaky)
        val b = Device("b", flaky)
        a.repository.put(EntityType.TRIP, "t", "t", trip)
        a.sync()
        b.sync()
        repeat(5) { a.note("n$it", "$it") }
        a.sync()

        flaky.truncate = { true }
        b.sync()
        assertEquals(0, b.state().notes.size)
        flaky.truncate = { false }
        b.sync()
        assertEquals(5, b.state().notes.size)
    }

    @Test
    fun `a connection lost between batches resumes where it was`() = runBlocking {
        val flaky = Flaky(InMemoryTransport())
        val a = Device("a", flaky)
        val b = Device("b", flaky)
        a.repository.put(EntityType.TRIP, "t", "t", trip)
        a.sync()
        a.note("n1", "uno")
        a.sync()

        flaky.failRead = { it.seq == 2L }
        try {
            b.sync()
            fail("The error must reach the caller")
        } catch (_: IOException) {
        }
        flaky.failRead = { false }
        b.sync()
        assertEquals(listOf("uno"), b.state().notes.map { it.value.text })
    }

    @Test
    fun `a failed or unacknowledged upload loses nothing and duplicates nothing`() = runBlocking {
        val mailbox = InMemoryTransport()
        val flaky = Flaky(mailbox)
        val a = Device("a", flaky)
        val b = Device("b", flaky)
        a.repository.put(EntityType.TRIP, "t", "t", trip)
        a.note("n1", "uno")

        flaky.failWrite = true
        runCatching { a.sync() }
        assertEquals(2, a.repository.outbox().size)
        flaky.failWrite = false
        flaky.loseAnswer = true
        runCatching { a.sync() }
        assertEquals("not confirmed, so still pending", 2, a.repository.outbox().size)
        flaky.loseAnswer = false
        a.sync()
        assertTrue(a.repository.outbox().isEmpty())

        b.sync()
        assertEquals(listOf("uno"), b.state().notes.map { it.value.text })
    }

    @Test
    fun `a photo download cut half way does not leave a damaged photo for good`() = runBlocking {
        val flaky = Flaky(InMemoryTransport())
        val a = Device("a", flaky)
        val b = Device("b", flaky)
        val bytes = ByteArray(4_000) { it.toByte() }
        File(a.media, "m1.jpg").apply { parentFile?.mkdirs(); writeBytes(bytes) }
        a.repository.put(EntityType.TRIP, "t", "t", trip)
        a.repository.put(EntityType.PHOTO, "t", "p", Photo("m1", "a", 1, "2026-10-09", width = 1, height = 1))
        a.sync()

        flaky.cutMediaDownload = true
        runCatching { b.sync() }
        flaky.cutMediaDownload = false
        b.sync()
        assertArrayEquals(bytes, File(b.media, "m1.jpg").readBytes())
    }

    @Test
    fun `unknown entities, operations and fields travel without breaking anything`() = runBlocking {
        val mailbox = InMemoryTransport()
        val b = Device("b", mailbox)
        fun event(n: Int, entity: String, op: String, data: String) =
            """{"id":"e$n","entity":"$entity","entityId":"x$n","tripId":"t","op":"$op",
                "hlc":"00180000000000$n-0000-a","future":{"a":[1]},"data":$data}"""
        val events = listOf(
            event(1, "trip", "put", """{"name":"N","startDate":"2026-10-09","endDate":"2026-10-09","baseCurrency":"EUR"}"""),
            event(2, "playlist", "put", """{"songs":3}"""),
            event(3, "note", "archive", "{}"),
            event(4, "note", "put", """{"authorId":"a","text":"ok","createdAt":1,"day":"2026-10-09","mood":{"x":null}}"""),
            event(5, "note", "put", """{"text":"incompleta"}"""),
        )
        mailbox.batches[BatchRef("t", "a", 1)] =
            """{"v":1,"deviceId":"a","seq":1,"extra":1,"events":[${events.joinToString(",")}]}"""
        b.sync()
        val state = b.repository.tripStateNow("t")!!
        assertEquals(listOf("ok"), state.notes.map { it.value.text })
    }

    // Delegated tickets across devices.

    private suspend fun Device.ticket() = repository.put(EntityType.RECEIPT, "t", "r", Receipt("m", "a", 1, "2026-10-09"))
    private suspend fun Device.reading(id: String, merchant: String) = repository.put(
        EntityType.RECEIPT_READING, "t", id, ReceiptReading("r", this.id, 1, true, merchant = merchant, amountMinor = 500),
    )
    private suspend fun Device.confirm(expenseId: String) = repository.put(
        EntityType.EXPENSE, "t", expenseId,
        Expense("a", "a", "Cena", 500, "EUR", "1", "food", "2026-10-09", listOf("a", "b"), "m"),
    )

    private suspend fun trio(): List<Device> {
        val mailbox = InMemoryTransport()
        val devices = listOf(Device("a", mailbox), Device("b", mailbox), Device("c", mailbox))
        devices[0].repository.put(EntityType.TRIP, "t", "t", trip)
        devices[0].ticket()
        devices.forEach { it.sync() }
        return devices
    }

    private suspend fun List<Device>.settle() = repeat(2) { forEach { it.sync() } }

    @Test
    fun `two readers at once end with the same proposal everywhere`() = runBlocking {
        val devices = trio()
        val (_, b, c) = devices
        b.time += 10
        b.reading("from-b", "B")
        c.time += 20
        c.reading("from-c", "C")
        devices.settle()
        for (device in devices) {
            val pending = device.state().pending.single()
            assertEquals(PendingReceipt.State.READY, pending.state)
            assertEquals("C", pending.proposal?.merchant)
            assertEquals(0L, device.state().totals.totalMinor)
        }
    }

    @Test
    fun `a reading that arrives after the confirmation changes nothing`() = runBlocking {
        val devices = trio()
        val (a, b, _) = devices
        b.reading("late", "B")
        a.confirm("e1")
        devices.settle()
        for (device in devices) {
            assertTrue(device.state().pending.isEmpty())
            assertEquals(500L, device.state().totals.totalMinor)
            assertTrue(device.state().duplicatedReceipts.isEmpty())
        }
    }

    @Test
    fun `two people confirming at once are warned on every phone and nothing is removed`() = runBlocking {
        val devices = trio()
        val (a, b, _) = devices
        a.confirm("e-a")
        b.confirm("e-b")
        devices.settle()
        for (device in devices) {
            assertEquals(setOf("m"), device.state().duplicatedReceipts)
            assertEquals(2, device.state().expenses.size)
            assertEquals(1000L, device.state().totals.totalMinor)
        }
        a.repository.delete(EntityType.EXPENSE, "t", "e-b")
        devices.settle()
        devices.forEach { assertTrue(it.state().duplicatedReceipts.isEmpty()) }
    }

    @Test
    fun `a ticket deleted while another phone reads it stays deleted`() = runBlocking {
        val devices = trio()
        val (a, b, _) = devices
        a.repository.delete(EntityType.RECEIPT, "t", "r")
        b.time += 60_000
        b.reading("meanwhile", "B")
        devices.settle()
        for (device in devices) {
            assertTrue(device.state().pending.isEmpty())
            assertEquals(0L, device.state().totals.totalMinor)
        }
    }
}
