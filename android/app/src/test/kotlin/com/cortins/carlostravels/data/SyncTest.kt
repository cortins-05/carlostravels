package com.cortins.carlostravels.data

import com.cortins.carlostravels.data.media.ImageStore
import com.cortins.carlostravels.data.sync.BatchRef
import com.cortins.carlostravels.data.sync.SyncEngine
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.OriginalFile
import com.cortins.carlostravels.domain.PendingReceipt
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Receipt
import com.cortins.carlostravels.domain.ReceiptReading
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val transport = InMemoryTransport()
    private var now = 1_000L

    private inner class Device(val id: String) {
        val db = testDatabase()
        val repository = TripRepository(db, id) { now++ }
        val media = File(folder.root, "$id/media")
        val originals = File(folder.root, "$id/originals")
        val engine = SyncEngine(
            repository, transport, { File(media, "$it.jpg") }, { mediaId, ext -> File(originals, "$mediaId.$ext") },
        )

        suspend fun state(): TripState = repository.tripStateNow("t")!!
    }

    /** The smallest thing that passes for a whole JPEG. */
    private val jpeg = byteArrayOf(-1, -40, 1, 2, 3, -1, -39)

    private val devices = mutableListOf<Device>()

    private fun device(id: String) = Device(id).also(devices::add)

    @After
    fun close() = devices.forEach { it.db.close() }

    private suspend fun Device.note(id: String, text: String) =
        repository.put(EntityType.NOTE, "t", id, Note("m", text, 1, "2026-10-09"))

    private fun TripState.texts() = notes.map { it.id to it.value.text }.sortedBy { it.first }

    @Test
    fun `two devices converge with late, reordered and repeated batches`() = runTest {
        val a = device("a")
        val b = device("b")
        a.repository.put(EntityType.TRIP, "t", "t", Trip("Lisboa", "2026-10-09", "2026-10-12", "EUR"))
        a.note("n1", "from a")
        a.engine.sync()
        b.engine.sync()

        // Both work offline on the same things.
        a.note("n1", "a edits first")
        a.note("n2", "a adds")
        b.note("n1", "b edits later")
        a.engine.sync()
        a.repository.delete(EntityType.NOTE, "t", "n2")
        a.note("n3", "a again")
        a.engine.sync()
        b.note("n4", "b adds")

        // b sees a's newest batch before the older one.
        val fromA = transport.batches.keys.filter { it.deviceId == "a" }.sortedBy { it.seq }
        transport.hidden += fromA[1]
        b.engine.sync()
        transport.hidden.clear()
        b.engine.sync()
        a.engine.sync()

        // The same batch uploaded twice under another name, and everything applied again.
        val copy = fromA[1]
        transport.batches[BatchRef(copy.tripId, copy.deviceId, 99)] = transport.batches.getValue(copy)
        a.engine.sync()
        b.engine.sync()

        val expected = listOf("n1" to "b edits later", "n3" to "a again", "n4" to "b adds")
        assertEquals(expected, a.state().texts())
        assertEquals(expected, b.state().texts())
    }

    @Test
    fun `events applied in any order and repeatedly give the same database`() = runTest {
        val source = device("source")
        source.repository.put(EntityType.TRIP, "t", "t", Trip("x", "2026-10-09", "2026-10-09", "EUR"))
        repeat(20) { source.note("n${it % 6}", "v$it") }
        source.repository.delete(EntityType.NOTE, "t", "n2")
        val events = source.repository.outbox()

        val random = Random(1)
        repeat(5) { round ->
            val other = device("other$round")
            (events + events).shuffled(random).chunked(7).forEach { other.repository.applyRemote(it) }
            assertEquals(source.state().texts(), other.state().texts())
            assertTrue(other.repository.outbox().isEmpty())
        }
    }

    @Test
    fun `local writes go through the outbox once`() = runTest {
        val a = device("a")
        a.repository.put(EntityType.TRIP, "t", "t", Trip("x", "2026-10-09", "2026-10-09", "EUR"))
        assertEquals(1, a.engine.sync().sentEvents)
        assertEquals(0, a.engine.sync().sentEvents)
        assertEquals(1, transport.batches.size)
    }

    @Test
    fun `a newer format is reported and applied later, not discarded`() = runTest {
        val b = device("b")
        val ref = BatchRef("t", "a", 1)
        transport.batches[ref] = """{"v":2,"deviceId":"a","seq":1,"events":[]}"""
        assertTrue(b.engine.sync().needsUpdate)
        assertTrue(b.engine.sync().needsUpdate)
    }

    @Test
    fun `delegated reading travels both ways`() = runTest {
        val iphone = device("iphone")
        val pixel = device("pixel")
        File(iphone.media, "m1.jpg").apply { parentFile?.mkdirs(); writeBytes(jpeg) }
        iphone.repository.put(EntityType.TRIP, "t", "t", Trip("x", "2026-10-09", "2026-10-09", "EUR"))
        iphone.repository.put(EntityType.RECEIPT, "t", "r", Receipt("m1", "me", 1, "2026-10-09"))
        iphone.engine.sync()
        pixel.engine.sync()
        assertArrayEquals(jpeg, File(pixel.media, "m1.jpg").readBytes())
        pixel.repository.put(
            EntityType.RECEIPT_READING, "t", "read", ReceiptReading("r", "pixel", 2, true, amountMinor = 100),
        )
        pixel.engine.sync()
        iphone.engine.sync()
        assertEquals(PendingReceipt.State.READY, iphone.state().pending.single().state)
    }

    @Test
    fun `originals are uploaded only when allowed and verified on download`() = runTest {
        val a = device("a")
        val b = device("b")
        val bytes = ByteArray(5000) { it.toByte() }
        val source = File(a.originals, "m1.heic").apply { parentFile?.mkdirs(); writeBytes(bytes) }
        val original = OriginalFile("heic", "image/heic", bytes.size.toLong(), ImageStore.sha256(source))
        a.repository.put(EntityType.TRIP, "t", "t", Trip("x", "2026-10-09", "2026-10-09", "EUR"))
        a.repository.put(EntityType.PHOTO, "t", "p", Photo("m1", "me", 1, "2026-10-09", width = 1, height = 1, original = original))

        a.engine.sync()
        assertTrue(transport.originals.isEmpty())
        a.engine.sync(originals = true)
        b.engine.sync()
        val target = File(b.originals, "m1.heic")
        assertFalse("Originals are only fetched on demand", target.exists())

        transport.originals["t/m1.heic"] = bytes.copyOf().also { it[0] = 99 }
        assertFalse(b.engine.fetchOriginal("t", "m1", original))
        assertFalse(target.exists())
        transport.originals["t/m1.heic"] = bytes
        assertTrue(b.engine.fetchOriginal("t", "m1", original))
        assertArrayEquals(bytes, target.readBytes())
        assertTrue("The author keeps the original", source.exists())
    }
}
