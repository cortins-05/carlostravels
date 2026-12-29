package com.cortins.carlostravels.ui.map

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Where the phone is, asked once and only while a place is being written. */
interface CurrentLocation {
    fun allowed(): Boolean

    /** Null when it cannot be known: location switched off, no signal, too slow. */
    suspend fun find(): GeoPoint?

    companion object {
        val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
}

/** Null where the app cannot know where it is, as in previews; then the point is chosen on the map. */
val LocalCurrentLocation = staticCompositionLocalOf<CurrentLocation?> { null }

class PhoneLocation(private val context: Context) : CurrentLocation {
    override fun allowed() = CurrentLocation.permissions.any(::granted)

    override suspend fun find(): GeoPoint? {
        val manager = context.getSystemService(LocationManager::class.java) ?: return null
        for (provider in providers()) {
            if (!runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)) continue
            withTimeoutOrNull(PATIENCE_MS) { ask(manager, provider) }?.let { return it }
        }
        return null
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun providers() = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) add(LocationManager.GPS_PROVIDER)
    }

    @SuppressLint("MissingPermission") // The permission can be withdrawn at any moment, so it is caught instead.
    private suspend fun ask(manager: LocationManager, provider: String): GeoPoint? =
        suspendCancellableCoroutine { waiting ->
            val signal = CancellationSignal()
            waiting.invokeOnCancellation { signal.cancel() }
            try {
                LocationManagerCompat.getCurrentLocation(
                    manager, provider, signal, ContextCompat.getMainExecutor(context),
                ) { found ->
                    // 0,0 is what a phone without a fix reports, not a place in the Atlantic.
                    val point = found?.let { GeoPoint(it.latitude, it.longitude) }
                        ?.takeIf { it.isValid && (it.lat != 0.0 || it.lng != 0.0) }
                    if (waiting.isActive) waiting.resume(point)
                }
            } catch (_: SecurityException) {
                if (waiting.isActive) waiting.resume(null)
            } catch (_: IllegalArgumentException) {
                if (waiting.isActive) waiting.resume(null)
            }
        }

    private companion object {
        const val PATIENCE_MS = 10_000L
    }
}
