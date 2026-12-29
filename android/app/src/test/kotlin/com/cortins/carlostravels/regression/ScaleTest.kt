package com.cortins.carlostravels.regression

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.Change
import com.cortins.carlostravels.data.TripRepository
import com.cortins.carlostravels.data.db.AppDatabase
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Member
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.export.MemoryPdf
import com.cortins.carlostravels.ui.SampleMedia
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.components.MediaSource
import com.cortins.carlostravels.ui.diary.DiaryActions
import com.cortins.carlostravels.ui.diary.DiaryScreen
import com.cortins.carlostravels.ui.memory.MemoryScreen
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import java.io.File
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A long trip of a family that photographs everything: nothing may grow faster than the trip. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScaleTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val day = "2026-10-09"
    private val media = listOf("alfama", "belem", "tranvia", "sintra")

    private fun changes(photos: Int, notes: Int, expenses: Int): List<Change> = buildList {
        add(Change.put(EntityType.TRIP, "t", "t", Trip("Lisboa", "2026-10-01", "2026-10-30", "EUR")))
        for (m in 1..4) add(Change.put(EntityType.MEMBER, "t", "m$m", Member("Viajera $m", "#0B5D53")))
        for (i in 0 until photos) {
            // Most on one day, as on the day of the wedding; the rest spread over the month.
            val on = if (i % 3 == 0) "2026-10-%02d".format(1 + i % 30) else day
            add(Change.put(EntityType.PHOTO, "t", "p$i", Photo(media[i % 4], "m${1 + i % 4}", i.toLong(), on, 38.7 + i * 1e-4, -9.1, "pie $i", 2560, 1920)))
        }
        for (i in 0 until notes) add(Change.put(EntityType.NOTE, "t", "n$i", Note("m1", "Nota $i ".repeat(20), i.toLong(), day)))
        for (i in 0 until expenses) {
            val among = listOf("m1", "m2", "m3", "m4").take(1 + i % 4)
            add(Change.put(EntityType.EXPENSE, "t", "e$i", Expense("m${1 + i % 4}", "m1", "Gasto $i", 100L + i, "EUR", "1", Category.FOOD, day, among)))
        }
    }

    private fun millis(block: () -> Unit): Long {
        val start = System.nanoTime()
        block()
        return (System.nanoTime() - start) / 1_000_000
    }

    @Test
    fun `a trip with thousands of entries is written and read in time that grows with it, not faster`() {
        val db = Room.databaseBuilder(context, AppDatabase::class.java, "scale.db").build()
        try {
            val repository = TripRepository(db, "dev")
            val times = mutableListOf<Pair<Int, Long>>()
            runBlocking {
                repository.write(changes(0, 0, 0))
                var written = 0
                for (target in listOf(500, 1000, 2000)) {
                    // One at a time, as an import does.
                    for (i in written until target) {
                        repository.put(EntityType.PHOTO, "t", "p$i", Photo(media[i % 4], "m1", i.toLong(), day, width = 10, height = 10))
                    }
                    written = target
                    repository.tripStateNow("t")
                    times += target to millis { runBlocking { repository.tripStateNow("t") } }
                }
                val state = repository.tripState("t") { "m1" }.first()!!
                assertEquals(2000, state.photos.size)
            }
            println("SCALE read ${times.joinToString { "${it.first} photos: ${it.second} ms" }}")
            // Four times the photos may cost four times the reading, with room for noise; not sixteen.
            assertTrue("$times", times.last().second <= maxOf(200, times.first().second * 10))
            assertTrue("$times", times.last().second < 3000)
        } finally {
            db.close()
        }
    }

    private class Counting(private val real: MediaSource) : MediaSource by real {
        val loads = AtomicInteger()

        // Every picture put on screen asks here first.
        override fun cached(file: File, maxSide: Int): ImageBitmap? {
            loads.incrementAndGet()
            return real.cached(file, maxSide)
        }
    }

    private fun state(photos: Int, notes: Int, expenses: Int): TripState {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        return try {
            runBlocking {
                val repository = TripRepository(db, "dev")
                repository.write(changes(photos, notes, expenses))
                repository.tripStateNow("t")!!.copy(myMemberId = "m1")
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `a day with a thousand photos opens the pictures on screen, not all of them`() {
        val big = state(1500, 200, 300)
        val counting = Counting(SampleMedia(context))
        val took = millis {
            compose.setContent {
                CarlosTravelsTheme {
                    CompositionLocalProvider(LocalMedia provides counting) { DiaryScreen(big, day, DiaryActions()) }
                }
            }
            compose.waitForIdle()
        }
        println("SCALE diary of ${big.photos.count { it.value.day == day }} photos on the day: ${counting.loads.get()} pictures opened, first frame $took ms")
        assertTrue("${counting.loads.get()}", counting.loads.get() in 1..40)
    }

    @Test
    fun `the keepsake of a thousand photos opens five`() {
        val big = state(1500, 200, 300)
        val counting = Counting(SampleMedia(context))
        compose.setContent {
            CarlosTravelsTheme {
                CompositionLocalProvider(LocalMedia provides counting) { MemoryScreen(big, null, {}, {}) }
            }
        }
        compose.waitForIdle()
        println("SCALE memory: ${counting.loads.get()} pictures opened")
        assertTrue("${counting.loads.get()}", counting.loads.get() in 1..10)
    }

    @Test
    fun `the PDF of hundreds of photos is written without holding them in memory`() {
        val big = state(400, 100, 300)
        val sample = SampleMedia(context)
        val runtime = Runtime.getRuntime()
        var written = 0L
        var peak = 0L
        System.gc()
        val before = runtime.totalMemory() - runtime.freeMemory()
        val out = object : OutputStream() {
            override fun write(b: Int) { written++ }

            override fun write(b: ByteArray, off: Int, len: Int) {
                written += len
                peak = maxOf(peak, runtime.totalMemory() - runtime.freeMemory())
            }
        }
        val took = millis { MemoryPdf(context, sample::full).write(big, out) }
        val grown = (peak - before) / (1024 * 1024)
        println("SCALE pdf: ${written / 1024} KB in $took ms, heap grew at most $grown MB over ${before / (1024 * 1024)} MB")
        assertTrue(written > 100_000)
        // The file itself is far larger than what may be held at once.
        assertTrue("$grown MB", grown < 96)
    }
}
