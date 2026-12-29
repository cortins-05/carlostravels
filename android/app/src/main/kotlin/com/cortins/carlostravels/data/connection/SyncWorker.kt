package com.cortins.carlostravels.data.connection

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cortins.carlostravels.CarlosTravelsApp
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** What the phone's connection allows right now. */
interface NetworkStatus {
    fun online(): Boolean

    /** Wifi or anything else that is not paid by volume. */
    fun unmetered(): Boolean

    /** Fires whenever either of the above may have changed. */
    fun changes(): Flow<Unit>
}

class SystemNetworkStatus(context: Context) : NetworkStatus {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    private fun capabilities() = manager?.activeNetwork?.let(manager::getNetworkCapabilities)

    override fun online() = capabilities()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true

    override fun unmetered() = capabilities()?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true

    override fun changes(): Flow<Unit> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(Unit)
            }

            override fun onLost(network: Network) {
                trySend(Unit)
            }
        }
        manager?.registerDefaultNetworkCallback(callback)
        awaitClose { manager?.unregisterNetworkCallback(callback) }
    }
}

/** Synchronisations the system runs by itself, also with the app closed or after a restart. */
interface SyncScheduler {
    /** Something changed here: send it as soon as there is network. */
    fun changed()

    /** Originals are waiting for wifi. */
    fun originalsWaiting()

    fun start()

    fun stop()
}

class WorkScheduler(private val context: Context) : SyncScheduler {
    private val work get() = WorkManager.getInstance(context)

    private fun request(network: NetworkType, delaySeconds: Long) = OneTimeWorkRequestBuilder<SyncWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
        .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        .build()

    override fun changed() {
        // One waiting run covers any number of changes; one already running may have missed
        // this one, so another is queued behind it.
        val query = work.getWorkInfosForUniqueWork(CHANGES)
        query.addListener(
            {
                val waiting = runCatching { query.get().any { it.state == WorkInfo.State.ENQUEUED } }
                    .getOrDefault(false)
                if (!waiting) {
                    work.enqueueUniqueWork(CHANGES, ExistingWorkPolicy.APPEND_OR_REPLACE, request(NetworkType.CONNECTED, 5))
                }
            },
            Runnable::run,
        )
    }

    override fun originalsWaiting() {
        work.enqueueUniqueWork(ORIGINALS, ExistingWorkPolicy.KEEP, request(NetworkType.UNMETERED, 0))
    }

    override fun start() {
        val periodic = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic)
        changed()
    }

    override fun stop() {
        listOf(CHANGES, ORIGINALS, PERIODIC).forEach { work.cancelUniqueWork(it) }
    }

    companion object {
        const val CHANGES = "sync-changes"
        const val ORIGINALS = "sync-originals"
        const val PERIODIC = "sync-periodic"
    }
}

class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val connection = (applicationContext as CarlosTravelsApp).container.connection
        connection.sync()
        return if (connection.state.value.problem?.temporary == true) Result.retry() else Result.success()
    }
}
