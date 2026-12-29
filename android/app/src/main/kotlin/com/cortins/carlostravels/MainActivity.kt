package com.cortins.carlostravels

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.cortins.carlostravels.ui.AppRoot
import com.cortins.carlostravels.ui.theme.applyWindowTheme

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        applyOverrideConfiguration(spanishResources())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Before the first frame, so that nothing of the other theme is ever seen.
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        applyWindowTheme(container.settings.themeMode.value.isDark(night == Configuration.UI_MODE_NIGHT_YES))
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
