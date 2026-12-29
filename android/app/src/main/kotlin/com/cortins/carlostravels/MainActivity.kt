package com.cortins.carlostravels

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.cortins.carlostravels.ui.AppRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        // Opening again from the recent apps list must not bring an old invitation back.
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) receive(intent)
        setContent { AppRoot(container) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    private val container get() = (application as CarlosTravelsApp).container

    /** Other apps can send anything here: it is only shown for confirmation after strict parsing. */
    private fun receive(intent: Intent) {
        val data = intent.data ?: return
        if (intent.action == Intent.ACTION_VIEW && data.scheme == "carlostravels") {
            container.receiveInvitation(data.toString())
        }
    }
}
