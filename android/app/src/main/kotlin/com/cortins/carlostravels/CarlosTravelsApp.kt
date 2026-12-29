package com.cortins.carlostravels

import android.app.Application
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CarlosTravelsApp : Application() {
    val container by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        val process = ProcessLifecycleOwner.get()
        // While on screen, the trips are shared as soon as anything allows it. In the
        // background WorkManager does it.
        process.lifecycleScope.launch {
            process.repeatOnLifecycle(Lifecycle.State.STARTED) {
                withContext(Dispatchers.Default) { container.connections.watch() }
            }
        }
        // Pending tickets are read only while the app is on screen: leaving it cancels the work.
        process.lifecycleScope.launch {
            process.repeatOnLifecycle(Lifecycle.State.STARTED) {
                withContext(Dispatchers.Default) {
                    container.refreshReader()
                    container.processor.run()
                }
            }
        }
    }
}
