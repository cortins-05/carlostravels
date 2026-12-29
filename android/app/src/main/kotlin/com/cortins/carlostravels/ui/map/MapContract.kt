package com.cortins.carlostravels.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.cortins.carlostravels.domain.Stop

data class GeoPoint(val lat: Double, val lng: Double) {
    val isValid: Boolean get() = lat in -90.0..90.0 && lng in -180.0..180.0

    companion object {
        /** Accepts "38.6916, -9.2160" as Google Maps copies it. */
        fun parse(text: String): GeoPoint? {
            val parts = text.split(',').map { it.trim().toDoubleOrNull() }
            if (parts.size != 2) return null
            val lat = parts[0] ?: return null
            val lng = parts[1] ?: return null
            return GeoPoint(lat, lng).takeIf { it.isValid }
        }
    }
}

data class MapContent(
    val stops: List<Stop> = emptyList(),
    /** Stops to bring into view; all of them when empty. */
    val focus: List<Stop> = emptyList(),
    /** The point being chosen, in picking mode. */
    val marker: GeoPoint? = null,
    val start: GeoPoint? = null,
    val onStopClick: (Stop) -> Unit = {},
    val onPick: ((GeoPoint) -> Unit)? = null,
    /** The night version of the map. */
    val dark: Boolean = false,
    /** Draw the route and drop the stickers in order: the first time of each visit. */
    val reveal: Boolean = false,
    val onRevealed: () -> Unit = {},
)

/** The map widget, swappable so that screens can be drawn without the native library. */
fun interface MapRenderer {
    @Composable
    fun Render(content: MapContent, modifier: Modifier)
}

val LocalMapRenderer = staticCompositionLocalOf<MapRenderer> { error("No MapRenderer provided") }
