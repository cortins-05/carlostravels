package com.cortins.carlostravels.ui.theme

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import com.cortins.carlostravels.data.ThemeMode

/** System bar icons that read on the page, and a window of the page's colour behind it. */
fun ComponentActivity.applyWindowTheme(dark: Boolean) {
    val clear = android.graphics.Color.TRANSPARENT
    val bars = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
    enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    window.setBackgroundDrawable((if (dark) DarkColors else LightColors).paper.toArgb().toDrawable())
}

/**
 * Tells the system the choice, which it remembers: from Android 12 the splash screen, drawn before
 * any code of the app runs, follows it too.
 */
fun applyNightMode(context: Context, mode: ThemeMode) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
        when (mode) {
            ThemeMode.AUTO -> UiModeManager.MODE_NIGHT_AUTO
            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
        },
    )
}

@Composable
fun WindowTheme(dark: Boolean) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    DisposableEffect(activity, dark) {
        activity.applyWindowTheme(dark)
        onDispose {}
    }
}

/**
 * Light status bar icons while a dark backdrop (the keepsake's teal, the photo viewer's black) is on
 * screen, whatever the theme. With [navigation], the navigation bar too.
 */
@Composable
fun DarkBackdrop(navigation: Boolean = false) {
    val activity = LocalActivity.current ?: return
    val dark = LocalDarkTheme.current
    DisposableEffect(activity, dark, navigation) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.isAppearanceLightStatusBars = false
        if (navigation) bars.isAppearanceLightNavigationBars = false
        onDispose {
            bars.isAppearanceLightStatusBars = !dark
            if (navigation) bars.isAppearanceLightNavigationBars = !dark
        }
    }
}
