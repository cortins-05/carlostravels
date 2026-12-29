package com.cortins.carlostravels.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.db.AppDatabase
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.Trip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** More than SQLite hands over at once (2 MB): what is read must not change halfway. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LargeLogTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `a long queue can be read while it is being sent and the trip while it changes`() = runBlocking {
        val db = Room.databaseBuilder(context, AppDatabase::class.java, "large.db").build()
        val repository = TripRepository(db, "d")
        val note = Note("m", "x".repeat(2000), 1, "2026-10-09")
        repository.put(EntityType.TRIP, "t", "t", Trip("Lisboa", "2026-10-09", "2026-10-12", "EUR"))
        repository.write(List(3000) { Change.put(EntityType.NOTE, "t", "n$it", note) })
        val ids = repository.outbox().map { it.id }
        val sending = launch(Dispatchers.Default) {
            ids.chunked(50).forEachIndexed { index, chunk ->
                repository.markSent(chunk)
                repository.delete(EntityType.NOTE, "t", "n$index")
            }
        }
        var reads = 0
        while (sending.isActive) {
            repository.outbox()
            val state = checkNotNull(repository.tripStateNow("t"))
            assertEquals(state.notes.size, state.notes.distinctBy { it.id }.size)
            reads++
        }
        assertTrue(reads > 0)
        db.close()
    }
}
