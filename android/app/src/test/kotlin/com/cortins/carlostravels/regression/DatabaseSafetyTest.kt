package com.cortins.carlostravels.regression

import android.content.Context
import android.database.sqlite.SQLiteFullException
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.Change
import com.cortins.carlostravels.data.TripRepository
import com.cortins.carlostravels.data.db.AppDatabase
import com.cortins.carlostravels.data.db.KeepingOpenHelperFactory
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.Trip
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The database is every trip on the phone: nothing may delete it without the person knowing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseSafetyTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val file get() = context.getDatabasePath("safety.db")
    private val damaged = mutableListOf<File>()

    private fun open() = KeepingOpenHelperFactory.open(context, "safety.db") { damaged += it }

    private fun write() {
        val db = open()
        runBlocking {
            val repository = TripRepository(db, "dev")
            repository.write(Change.put(EntityType.TRIP, "t", "t", Trip("Lisboa", "2026-10-09", "2026-10-12", "EUR")))
            // Enough rows to fill several pages.
            repository.write((1..300).map { Change.put(EntityType.NOTE, "t", "n$it", Note("m", "Nota $it ".repeat(20), 1, "2026-10-09")) })
        }
        db.close()
        File(file.path + "-wal").delete()
        File(file.path + "-shm").delete()
    }

    private fun trips(db: AppDatabase) = runBlocking { TripRepository(db, "dev").tripList().map { it.value.name } }

    private fun setAside() = file.parentFile!!.listFiles { it -> KeepingOpenHelperFactory.DAMAGED in it.name }!!.toList()

    @Test
    fun `a file that is no longer a database is set aside, not deleted`() {
        write()
        val bytes = file.readBytes()
        for (index in 0 until 200) bytes[index] = 0x55
        file.writeBytes(bytes)

        val db = open()
        // The app starts empty, which the person is told about, and the old bytes are all there.
        assertEquals(emptyList<String>(), trips(db))
        db.close()
        assertEquals(1, damaged.size)
        assertEquals(damaged, setAside().filter { !it.name.endsWith("-wal") && !it.name.endsWith("-shm") })
        assertArrayEquals(bytes, damaged.single().readBytes())
    }

    @Test
    fun `damage found while reading is set aside too`() {
        write()
        val bytes = file.readBytes()
        assertTrue(bytes.size > 5 * 4096)
        // The header is fine; the pages after the first are rubbish.
        for (index in 4096 until bytes.size) bytes[index] = 0x55
        file.writeBytes(bytes)

        val db = open()
        // Either the read fails or an empty database takes its place: never a half read trip.
        val result = runCatching { runBlocking { TripRepository(db, "dev").tripStateNow("t") } }
        runCatching { db.close() }
        assertTrue(result.toString(), result.isFailure || result.getOrNull() == null)
        assertEquals(1, damaged.size)
        assertArrayEquals(bytes, damaged.single().readBytes())
    }

    @Test
    fun `a database that fails to open is left alone and opens the next time`() {
        write()
        val before = file.readBytes()
        var broken = true
        fun build() = Room.databaseBuilder(context, AppDatabase::class.java, "safety.db")
            .openHelperFactory(KeepingOpenHelperFactory { damaged += it })
            .addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    if (broken) throw SQLiteFullException("database or disk is full")
                }
            })
            .build()

        val failing = build()
        val result = runCatching { trips(failing) }
        runCatching { failing.close() }
        assertTrue(result.toString(), result.isFailure)
        assertTrue(file.exists())
        assertArrayEquals(before, file.readBytes())
        assertTrue(damaged.isEmpty())

        broken = false
        val db = build()
        assertEquals(listOf("Lisboa"), trips(db))
        db.close()
    }
}
