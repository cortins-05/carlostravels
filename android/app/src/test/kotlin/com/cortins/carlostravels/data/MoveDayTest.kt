package com.cortins.carlostravels.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.db.AppDatabase
import com.cortins.carlostravels.data.sync.SyncEngine
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Member
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Place
import com.cortins.carlostravels.domain.Stops
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.export.MemoryPdf
import com.cortins.carlostravels.ui.memory.highlights
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Something moved to another day is on that day everywhere, on this phone and on the others. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MoveDayTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var now = 1_800_000_000_000L
    private val friday = "2026-10-09"
    private val saturday = "2026-10-10"

    private fun at(day: String, hour: Int) =
        LocalDateTime.parse("${day}T%02d:00:00".format(hour)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val morning = Photo("early", "m", at(friday, 9), friday, 38.70, -9.20, width = 4, height = 3)
    private val evening = Photo("late", "m", at(friday, 20), friday, 38.80, -9.30, width = 4, height = 3)
    private val noon = Photo("noon", "m", at(saturday, 12), saturday, 38.60, -9.10, width = 4, height = 3)

    private fun <T> withRepository(block: suspend (TripRepository) -> T): T {
        val db = Room.databaseBuilder(context, AppDatabase::class.java, "move.db").build()
        try {
            return runBlocking { block(TripRepository(db, "dev") { now++ }) }
        } finally {
            db.close()
        }
    }

    private suspend fun TripRepository.seed() = write(
        Change.put(EntityType.TRIP, "t", "t", Trip("Lisboa", friday, saturday, "EUR")),
        Change.put(EntityType.MEMBER, "t", "m", Member("Ana", "#0B5D53")),
        Change.put(EntityType.PHOTO, "t", "early", morning),
        Change.put(EntityType.PHOTO, "t", "late", evening),
        Change.put(EntityType.PHOTO, "t", "noon", noon),
    )

    private fun TripState.on(day: String) = photos.filter { it.value.day == day }.map { it.value.mediaId }

    private fun pdfPages(state: TripState): Int {
        val out = ByteArrayOutputStream()
        MemoryPdf(context) { File(folder.root, "missing") }.write(state, out)
        return Regex("/Type /Pages /Count (\\d+)").find(String(out.toByteArray(), Charsets.ISO_8859_1))!!.groupValues[1].toInt()
    }

    @Test
    fun `a moved photo takes its place on the new day everywhere and stays there`() {
        val moved = evening.copy(day = saturday, takenAt = Dates.onDay(saturday, evening.takenAt))
        val before = withRepository { repository ->
            repository.seed()
            val state = repository.tripStateNow("t")!!
            val sent = repository.outbox().size
            repository.put(EntityType.PHOTO, "t", "late", moved)
            // One more event of the usual kind, waiting to be sent.
            assertEquals(sent + 1, repository.outbox().size)
            assertEquals(EntityType.PHOTO, repository.outbox().last().entity)
            state
        }
        assertEquals(listOf("early", "late"), before.on(friday))

        // Read again from the file, as after closing the app.
        val after = withRepository { it.tripStateNow("t")!! }
        assertEquals(listOf("early"), after.on(friday))
        // By its time of day: after the photo taken at noon.
        assertEquals(listOf("noon", "late"), after.on(saturday))
        assertEquals("20:00", Dates.time(after.photos.first { it.id == "late" }.value.takenAt))
        // The map, its day cards and the route order.
        assertEquals(
            listOf(friday to listOf("early"), saturday to listOf("noon"), saturday to listOf("late")),
            Stops.of(after).map { it.day to it.photoMediaIds },
        )
        // The collage of the keepsake.
        assertEquals(listOf("early", "noon", "late"), highlights(after.photos, 5).map { it.value.mediaId })
    }

    @Test
    fun `the keepsake PDF has no page left for a day that was emptied`() {
        withRepository { repository ->
            repository.seed()
            val two = pdfPages(repository.tripStateNow("t")!!)
            repository.put(EntityType.PHOTO, "t", "noon", noon.copy(day = friday, takenAt = Dates.onDay(friday, noon.takenAt)))
            assertEquals(two - 1, pdfPages(repository.tripStateNow("t")!!))
        }
    }

    @Test
    fun `notes and places move the same way and keep their time`() {
        val note = Note("m", "Llegamos", at(friday, 18), friday)
        val place = Place("m", "Torre", 38.69, -9.21, at(friday, 17), friday)
        withRepository { repository ->
            repository.seed()
            repository.put(EntityType.NOTE, "t", "n", note)
            repository.put(EntityType.PLACE, "t", "p", place)
            repository.put(EntityType.NOTE, "t", "n", note.copy(day = saturday, createdAt = Dates.onDay(saturday, note.createdAt)))
            repository.put(EntityType.PLACE, "t", "p", place.copy(day = saturday, visitedAt = Dates.onDay(saturday, place.visitedAt)))
        }
        val after = withRepository { it.tripStateNow("t")!! }
        assertEquals("18:00", Dates.time(after.notes.single().value.createdAt))
        assertEquals(saturday, Dates.dayOf(after.notes.single().value.createdAt))
        assertEquals("Torre", after.dayPlace(saturday))
        assertEquals(null, after.dayPlace(friday))
        assertEquals("17:00", Dates.time(after.places.single().value.visitedAt))
    }

    @Test
    fun `the other phones see it move`() = runTest {
        val transport = InMemoryTransport()
        val databases = listOf(testDatabase(), testDatabase())
        fun phone(index: Int): Pair<TripRepository, SyncEngine> {
            val repository = TripRepository(databases[index], "phone$index") { now++ }
            val engine = SyncEngine(
                repository, transport, { File(folder.root, "$index-$it.jpg") }, { id, ext -> File(folder.root, "$index-$id.$ext") },
            )
            return repository to engine
        }
        val mine = phone(0)
        val theirs = phone(1)
        mine.first.seed()
        mine.second.sync()
        theirs.second.sync()
        mine.first.put(EntityType.PHOTO, "t", "late", evening.copy(day = saturday, takenAt = Dates.onDay(saturday, evening.takenAt)))
        mine.second.sync()
        theirs.second.sync()
        assertEquals(listOf("noon", "late"), theirs.first.tripStateNow("t")!!.on(saturday))
        databases.forEach { it.close() }
    }
}
