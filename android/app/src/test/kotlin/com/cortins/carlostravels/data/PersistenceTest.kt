package com.cortins.carlostravels.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.db.AppDatabase
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.Member
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.OriginalFile
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Place
import com.cortins.carlostravels.domain.Receipt
import com.cortins.carlostravels.domain.ReceiptReading
import com.cortins.carlostravels.domain.Trip
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A real database file, closed and opened again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PersistenceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var now = 1_800_000_000_000L

    private fun <T> withRepository(block: suspend (TripRepository) -> T): T {
        val db = Room.databaseBuilder(context, AppDatabase::class.java, "persistence.db").build()
        try {
            return runBlocking { block(TripRepository(db, "dev") { now }) }
        } finally {
            db.close()
        }
    }

    private val note = Note("m1", "Ñandú «citas» 🌊\nsegunda línea", 5, "2026-10-09")
    private val expense = Expense(
        "m1", "m2", "Cena", 999_999_999_999_999, "KWD", "0.000000000001", "food", "2026-10-10",
        listOf("m1", "m2"), "ticket",
    )
    private val photo = Photo(
        "media", "m1", 7, "2026-10-09", -33.86, 151.2, "pie", 2560, 1920,
        OriginalFile("heic", "image/heic", 5_000_000_000, "ab"),
    )

    @Test
    fun `everything written is there after reopening`() {
        val before = withRepository { repository ->
            repository.write(
                Change.put(EntityType.TRIP, "t", "t", Trip("Lisboa", "2026-10-09", "2026-10-12", "EUR", closedAt = 3)),
                Change.put(EntityType.MEMBER, "t", "m1", Member("Ana", "#0B5D53")),
                Change.put(EntityType.MEMBER, "t", "m2", Member("Luis", "#B01E52")),
                Change.put(EntityType.NOTE, "t", "n", note),
                Change.put(EntityType.EXPENSE, "t", "e", expense),
                Change.put(EntityType.PHOTO, "t", "p", photo),
                Change.put(EntityType.PLACE, "t", "pl", Place("m2", "Torre", 38.6916, -9.216, 8, "2026-10-10", "bonita")),
                Change.put(EntityType.RECEIPT, "t", "r", Receipt("ticket2", "m1", 9, "2026-10-10")),
                Change.put(
                    EntityType.RECEIPT_READING, "t", "rr",
                    ReceiptReading("r", "other", 10, false, currency = "EUR"),
                ),
            )
            repository.tripStateNow("t")!!
        }
        withRepository { repository ->
            val after = repository.tripStateNow("t")!!
            assertEquals(before, after)
            assertEquals(note, after.notes.single().value)
            assertEquals(expense, after.expenses.single().value)
            assertEquals(photo, after.photos.single().value)
            assertEquals(listOf("Ana", "Luis"), after.members.map { it.value.name })
            assertEquals(9, repository.outbox().size)
        }
    }

    @Test
    fun `edits and deletes made after reopening win even if the phone clock went back`() {
        withRepository {
            it.put(EntityType.TRIP, "t", "t", Trip("x", "2026-10-09", "2026-10-09", "EUR"))
            it.put(EntityType.NOTE, "t", "n1", note)
            it.put(EntityType.NOTE, "t", "n2", note)
        }
        now -= 48 * 3_600_000L
        withRepository {
            it.put(EntityType.NOTE, "t", "n1", note.copy(text = "editada"))
            it.delete(EntityType.NOTE, "t", "n2")
        }
        withRepository {
            assertEquals(listOf("editada"), it.tripStateNow("t")!!.notes.map { n -> n.value.text })
            val hlcs = it.outbox().map { e -> e.hlc }
            assertEquals(5, hlcs.toSet().size)
        }
        withRepository {
            it.delete(EntityType.TRIP, "t", "t")
            assertNull(it.tripStateNow("t"))
            assertEquals(emptyList<Any>(), it.trips().first())
        }
    }

    @Test
    fun `the settings of the phone survive a restart`() {
        val first = Settings(context)
        first.saveProfile(Profile("Ana", "#0B5D53"))
        first.saveGroup(Group("3f2b8c1a-9d4e-4a6b-8c2f-1e5d7a9b0c3d", "Los Muñoz"))
        first.setMyMember("t", "m2")

        val second = Settings(context)
        assertEquals(first.deviceId, second.deviceId)
        assertEquals(Profile("Ana", "#0B5D53"), second.profile.value)
        assertEquals("Los Muñoz", second.groups.value.single().name)
        assertEquals("m2", second.myMember("t", listOf("m1" to "Ana", "m2" to "Otra")))
        // The stored member was removed: fall back to the one with my name.
        assertEquals("m1", second.myMember("t", listOf("m3" to "Zoe", "m1" to "ana")))
    }
}
