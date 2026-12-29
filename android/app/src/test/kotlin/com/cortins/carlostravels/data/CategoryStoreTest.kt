package com.cortins.carlostravels.data

import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Trip
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The six categories of always have the same id in every trip: they must not collide. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CategoryStoreTest {
    private val trip = Trip("Lisboa", "2026-10-09", "2026-10-12", "EUR")
    private val comer = Category("Comer", "coffee", "#0B5D53")
    private val cenas = Category("Cenas", "drink", "#B01E52")

    @Test
    fun `two trips change the same category of always`() = runTest {
        val repository = TripRepository(testDatabase(), "d")
        repository.put(EntityType.TRIP, "a", "a", trip)
        repository.put(EntityType.TRIP, "b", "b", trip)
        repository.put(EntityType.CATEGORY, "a", Category.FOOD, comer)
        repository.put(EntityType.CATEGORY, "b", Category.FOOD, cenas)
        assertEquals(comer, repository.tripStateNow("a")!!.categories[Category.FOOD])
        assertEquals(cenas, repository.tripStateNow("b")!!.categories[Category.FOOD])
        // Changing one again finds its own, not the other's.
        repository.put(EntityType.CATEGORY, "a", Category.FOOD, comer.copy(replacedBy = Category.OTHER))
        assertEquals(Category.OTHER, repository.tripStateNow("a")!!.categories.resolve(Category.FOOD))
        assertEquals(Category.FOOD, repository.tripStateNow("b")!!.categories.resolve(Category.FOOD))
    }

    @Test
    fun `events keep the plain id and arrive whole at another phone`() = runTest {
        val here = TripRepository(testDatabase(), "here")
        here.put(EntityType.TRIP, "a", "a", trip)
        here.put(EntityType.TRIP, "b", "b", trip)
        here.put(EntityType.CATEGORY, "a", Category.FOOD, comer)
        here.put(EntityType.CATEGORY, "b", Category.FOOD, cenas)
        val events = here.outbox()
        assertEquals(
            listOf(Category.FOOD, Category.FOOD),
            events.filter { it.entity == EntityType.CATEGORY }.map { it.entityId },
        )
        val there = TripRepository(testDatabase(), "there")
        there.applyRemote(events.reversed())
        assertEquals(comer, there.tripStateNow("a")!!.categories[Category.FOOD])
        assertEquals(cenas, there.tripStateNow("b")!!.categories[Category.FOOD])
    }
}
