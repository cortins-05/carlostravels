package com.cortins.carlostravels.regression

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.InMemoryTransport
import com.cortins.carlostravels.data.TripRepository
import com.cortins.carlostravels.data.db.AppDatabase
import com.cortins.carlostravels.data.sync.BatchRef
import com.cortins.carlostravels.data.sync.SyncEngine
import com.cortins.carlostravels.data.testDatabase
import com.cortins.carlostravels.domain.Batch
import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.EntityState
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Event
import com.cortins.carlostravels.domain.EventCodec
import com.cortins.carlostravels.domain.Hlc
import com.cortins.carlostravels.domain.Merge
import com.cortins.carlostravels.domain.Money
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Place
import com.cortins.carlostravels.domain.Record
import com.cortins.carlostravels.domain.Stops
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.domain.isRealPosition
import com.cortins.carlostravels.receipts.AiReceiptReader
import com.cortins.carlostravels.receipts.ModelDownload
import com.cortins.carlostravels.receipts.ModelStatus
import com.cortins.carlostravels.receipts.ReadResult
import com.cortins.carlostravels.receipts.ReceiptProcessor
import java.io.File
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DataRegressionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val now = 1_767_225_600_000L
    private val day = 24L * 60 * 60 * 1000

    private fun note(millis: Long, text: String, device: String = "b") = Event(
        "e-$text", EntityType.NOTE, "n-$text", "t", "put", Hlc(millis, 0, device).encode(),
        EventCodec.encodeData(Note("a", text, 1, "2026-01-01")),
    )

    @Test
    fun `stamps are validated strictly`() {
        for (bad in listOf("zzz", "001767225600000-0003-a b", "001767225600000-0003-../x", "00176722560000\u0660-0003-d")) {
            assertNull(bad, Hlc.parse(bad))
            assertNull(bad, Merge.apply(null, Event("i", "note", "1", "t", "put", bad)))
        }
        val damaged = EntityState("note", "1", "t", "zzz", false, JsonObject(emptyMap()))
        assertNotNull(Merge.apply(damaged, note(now, "x")))
    }

    @Test
    fun `stamps from the future wait without moving the local clock`() = runTest {
        var clock = now
        val repository = TripRepository(testDatabase(), "a") { clock }
        repository.put(EntityType.TRIP, "t", "t", Trip("x", "2026-01-01", "2026-01-02", "EUR"))
        val events = listOf(note(now + day, "limit"), note(now + day + 1, "future"), note(999_999_999_999_999, "forever"))
        assertEquals(2, repository.applyRemote(events + Event("m", "note", "m", "t", "put", "zzz")))
        assertEquals(listOf("limit"), repository.tripStateNow("t")!!.notes.map { it.value.text })
        repository.put(EntityType.NOTE, "t", "mine", Note("a", "mine", 2, "2026-01-01"))
        // Just after the accepted one, nowhere near the rejected ones.
        assertEquals(now + day, Hlc.parse(repository.outbox().last().hlc)!!.millis)
        clock = now + 2
        assertEquals(1, repository.applyRemote(events))
    }

    @Test
    fun `a batch with future events is read again later`() = runTest {
        var clock = now
        val transport = InMemoryTransport()
        transport.batches[BatchRef("t", "b", 1)] =
            EventCodec.encodeBatch(Batch(1, "b", 1, listOf(note(now + 2 * day, "later"))))
        val repository = TripRepository(testDatabase(), "a") { clock }
        repository.put(EntityType.TRIP, "t", "t", Trip("x", "2026-01-01", "2026-01-02", "EUR"))
        val engine = SyncEngine(repository, transport, { File(context.cacheDir, it) }, { m, _ -> File(context.cacheDir, m) })
        assertEquals(0, engine.sync().receivedBatches)
        assertTrue(repository.tripStateNow("t")!!.notes.isEmpty())
        clock = now + 2 * day
        assertEquals(1, engine.sync().receivedBatches)
        assertEquals(1, repository.tripStateNow("t")!!.notes.size)
    }

    @Test
    fun `grouping mistakes and exponents are rejected`() {
        for (text in listOf("1.2.3,4", "1,2,3.4", "1.2,5", "12.34,5", "0.234,5", "1,234.5,6")) {
            assertNull(text, Money.parse(text, "EUR"))
        }
        assertEquals(123_456L, Money.parse("1.234,56", "EUR"))
        for (rate in listOf("1e5", "1e2000000000", "1E-3", "-2", "+2", "1".repeat(40))) assertNull(rate, Money.parseRate(rate))
        assertNull(Money.toBaseOrNull(100, "USD", "1e2000000000", "EUR"))
        assertNull(Money.toBaseOrNull(Long.MAX_VALUE, "USD", "2", "EUR"))
    }

    @Test
    fun `impossible positions never reach the map`() {
        assertFalse(isRealPosition(Double.NaN, 1.0))
        assertFalse(isRealPosition(1.0, Double.POSITIVE_INFINITY))
        assertFalse(isRealPosition(200.0, 10.0))
        assertFalse(isRealPosition(0.0, 0.0))
        assertTrue(isRealPosition(0.0, 10.0))
        val photo = { lat: Double -> Record("p$lat", "t", Photo("m", "a", 1, "2026-01-01", lat, 10.0, width = 1, height = 1)) }
        val state = TripState(
            Record("t", "t", Trip("x", "2026-01-01", "2026-01-02", "EUR")),
            photos = listOf(photo(200.0), photo(Double.NaN), photo(38.0)),
            places = listOf(Record("z", "t", Place("a", "nowhere", 0.0, 0.0, 1, "2026-01-01"))),
        )
        assertEquals(listOf(38.0), Stops.of(state).map { it.lat })
    }

    @Test
    fun `a ticket not read because the model was missing is read once it is there`() = runTest {
        var reads = 0
        val reader = object : AiReceiptReader {
            override suspend fun status() = ModelStatus.AVAILABLE
            override fun download() = emptyFlow<ModelDownload>()
            override suspend fun read(image: File, baseCurrency: String, categories: CategorySet): ReadResult {
                reads++
                return ReadResult.Failed()
            }
        }
        val repository = TripRepository(testDatabase(), "a")
        repository.put(EntityType.TRIP, "t", "t", Trip("x", "2026-01-01", "2026-01-02", "EUR"))
        repository.put(EntityType.RECEIPT, "t", "r", com.cortins.carlostravels.domain.Receipt("m", "a", 1, "2026-01-01"))
        val image = File(context.cacheDir, "m.jpg").apply { writeText("x") }
        val processor = ReceiptProcessor(repository, reader, { image })
        processor.markAttempted("r")
        processor.drain()
        assertEquals(0, reads)
        processor.unmarkAttempted("r")
        processor.drain()
        assertTrue(reads > 0)
    }

    @Test
    fun `the committed version 1 schema opens with the current code`() = runTest {
        val file = File(System.getProperty("schemasDir"), "com.cortins.carlostravels.data.db.AppDatabase/1.json")
        val schema = EventCodec.json.parseToJsonElement(file.readText()).jsonObject.getValue("database").jsonObject
        assertEquals(1, schema.getValue("version").jsonPrimitive.int)
        val path = context.getDatabasePath("v1.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            for (entity in schema.getValue("entities").jsonArray.map { it.jsonObject }) {
                val table = entity.getValue("tableName").jsonPrimitive.content
                val sql = listOf(entity) + entity["indices"]?.jsonArray.orEmpty().map { it.jsonObject }
                sql.forEach { db.execSQL(it.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table)) }
            }
            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL("INSERT INTO meta (`key`, value) VALUES ('k', 'kept')")
            db.version = 1
        }
        val database = Room.databaseBuilder(context, AppDatabase::class.java, "v1.db").allowMainThreadQueries().build()
        assertEquals("kept", database.dao().meta("k"))
        database.close()
    }
}
