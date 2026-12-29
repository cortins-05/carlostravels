package com.cortins.carlostravels.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri
import com.cortins.carlostravels.R

/** Opens the point in Google Maps, or in the browser when the app is not installed. */
fun openInMaps(context: Context, lat: Double, lng: Double) {
    val uri = "https://www.google.com/maps/search/?api=1&query=$lat%2C$lng".toUri()
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.no_app_for_link, Toast.LENGTH_SHORT).show()
    }
}
