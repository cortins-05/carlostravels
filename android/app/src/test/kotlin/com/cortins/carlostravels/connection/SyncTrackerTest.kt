package com.cortins.carlostravels.connection

import com.cortins.carlostravels.data.sync.Item
import com.cortins.carlostravels.data.sync.Load
import com.cortins.carlostravels.data.sync.SyncProgress
import com.cortins.carlostravels.data.sync.SyncTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncTrackerTest {
    private fun photo(n: Int, bytes: Long = 100) = Item(true, Load.PHOTOS, "p$n", bytes)

    @Test
    fun `totals only grow and the bar never goes back`() {
        val seen = mutableListOf<SyncProgress>()
        var time = 0L
        val tracker = SyncTracker(seen::add, now = { time.also { time += 1000 } })
        tracker.include(listOf(photo(1), photo(2)))
        tracker.done(true, Load.PHOTOS, "p1")
        // Added while the run goes: the totals grow, the bar stays.
        tracker.include(listOf(photo(1), photo(2), photo(3), photo(4)))
        tracker.done(true, Load.PHOTOS, "p1")
        val now = tracker.snapshot()
        assertEquals(1, now.up(Load.PHOTOS).done)
        assertEquals(4, now.up(Load.PHOTOS).total)
        assertEquals(0.5f, now.upFraction)
        val totals = seen.map { it.up(Load.PHOTOS).total }
        assertEquals(totals.sorted(), totals)
        val bars = seen.mapNotNull { it.upFraction }
        assertEquals(bars.sorted(), bars)
    }

    @Test
    fun `hundreds of photos are told a few times, and the end always`() {
        val seen = mutableListOf<SyncProgress>()
        var time = 0L
        val tracker = SyncTracker(seen::add, now = { time })
        tracker.include((1..600).map { photo(it) })
        for (n in 1..600) {
            time += 1
            tracker.done(true, Load.PHOTOS, "p$n")
        }
        assertTrue("told ${seen.size} times", seen.size < 8)
        assertEquals(600, seen.last().up(Load.PHOTOS).done)
    }

    @Test
    fun `a resumed file starts where the mailbox had it, and unknown sizes are not invented`() {
        val seen = mutableListOf<SyncProgress>()
        val tracker = SyncTracker(seen::add, now = { 0 })
        tracker.include(listOf(Item(true, Load.ORIGINALS, "o", 1000), Item(false, Load.PHOTOS, "d")))
        tracker.sent(Load.ORIGINALS, "o", 800)
        assertEquals(800, seen.last().up(Load.ORIGINALS).doneBytes)
        assertEquals(0.8f, seen.last().upFraction)
        assertEquals(0, seen.last().down(Load.PHOTOS).bytes)
        assertEquals(0f, seen.last().downFraction)
        assertNull(SyncTracker.waiting(emptyList()).upFraction)
    }
}
