package com.cortins.carlostravels.connection

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.cortins.carlostravels.data.connection.WorkScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What is asked of Android. Keeping it across restarts and reboots is WorkManager's own job. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SchedulerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var scheduler: WorkScheduler

    @Before
    fun start() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context, Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        scheduler = WorkScheduler(context)
    }

    private fun work(name: String) = WorkManager.getInstance(context).getWorkInfosForUniqueWork(name).get()

    @Test
    fun `many changes make one waiting job that needs a network`() {
        repeat(5) { scheduler.changed() }
        val job = work(WorkScheduler.CHANGES).single()
        assertEquals(WorkInfo.State.ENQUEUED, job.state)
        assertEquals(NetworkType.CONNECTED, job.constraints.requiredNetworkType)
    }

    @Test
    fun `a change neither piles up runs nor waits for a long pause after failures`() {
        val running = WorkInfo.State.RUNNING to 1
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, WorkScheduler.next(emptyList()))
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, WorkScheduler.next(listOf(running)))
        assertEquals(null, WorkScheduler.next(listOf(running, WorkInfo.State.BLOCKED to 0)))
        assertEquals(null, WorkScheduler.next(listOf(WorkInfo.State.ENQUEUED to 0)))
        assertEquals(ExistingWorkPolicy.REPLACE, WorkScheduler.next(listOf(WorkInfo.State.ENQUEUED to 6)))
        assertEquals(
            ExistingWorkPolicy.REPLACE,
            WorkScheduler.next(listOf(WorkInfo.State.ENQUEUED to 6, WorkInfo.State.BLOCKED to 0)),
        )
    }

    @Test
    fun `originals wait for a network that is not paid by volume`() {
        scheduler.originalsWaiting()
        scheduler.originalsWaiting()
        assertEquals(NetworkType.UNMETERED, work(WorkScheduler.ORIGINALS).single().constraints.requiredNetworkType)
    }

    @Test
    fun `connected phones also run now and then, and disconnecting cancels everything`() {
        scheduler.start()
        assertEquals(6 * 3_600_000L, work(WorkScheduler.PERIODIC).single().periodicityInfo!!.repeatIntervalMillis)
        scheduler.originalsWaiting()
        scheduler.stop()
        for (name in listOf(WorkScheduler.CHANGES, WorkScheduler.ORIGINALS, WorkScheduler.PERIODIC)) {
            assertTrue(name, work(name).all { it.state == WorkInfo.State.CANCELLED })
        }
    }
}
