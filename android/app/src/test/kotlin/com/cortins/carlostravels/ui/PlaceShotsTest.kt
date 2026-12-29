package com.cortins.carlostravels.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.diary.DiaryActions
import com.cortins.carlostravels.ui.diary.DiaryScreen
import com.cortins.carlostravels.ui.edit.PlaceEditor
import com.cortins.carlostravels.ui.map.CurrentLocation
import com.cortins.carlostravels.ui.map.GeoPoint
import com.cortins.carlostravels.ui.map.LocalCurrentLocation
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.cortins.carlostravels.ui.trip.AskedPhoto
import com.cortins.carlostravels.ui.trip.PhotoDayQuestion
import com.cortins.carlostravels.ui.trip.Tab
import com.cortins.carlostravels.ui.trip.TripScaffold
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Place photos, the suggested position and the question about dates, by day and by night. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaceShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private var dark by mutableStateOf(false)
    private val state = SampleData.state.let { sample ->
        sample.copy(
            photos = sample.photos.map {
                if (it.id == "belem" || it.id == "pasteis") it.copy(value = it.value.copy(placeId = "p1")) else it
            },
        )
    }

    private fun show(fontScale: Float = 1f, location: CurrentLocation? = null, content: @Composable () -> Unit) {
        val media = SampleMedia(ApplicationProvider.getApplicationContext<Context>())
        compose.setContent {
            val density = LocalDensity.current
            CarlosTravelsTheme(dark) {
                CompositionLocalProvider(
                    LocalMedia provides media,
                    LocalCurrentLocation provides location,
                    LocalDensity provides Density(density.density, fontScale),
                    content = content,
                )
            }
        }
    }

    private fun both(name: String, screen: Boolean = false) {
        val folder = System.getProperty("shotsDir")
        for ((night, suffix) in listOf(false to "claro", true to "oscuro")) {
            dark = night
            compose.waitForIdle()
            if (screen) {
                captureScreenRoboImage("$folder/$name-$suffix.png")
            } else {
                compose.onRoot().captureRoboImage("$folder/$name-$suffix.png")
            }
        }
    }

    private class Fixed(val point: GeoPoint?) : CurrentLocation {
        override fun allowed() = true
        override suspend fun find() = point
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h1100dp-xhdpi")
    fun `place form with photos and the current position`() {
        val place = state.places.first().value
        val folder = ApplicationProvider.getApplicationContext<Context>().cacheDir
        val shot = java.io.File(folder, "new.jpg")
        shot.outputStream().use {
            Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(90, 140, 120)) }
                .compress(Bitmap.CompressFormat.JPEG, 90, it)
        }
        show(location = Fixed(GeoPoint(38.6979, -9.2065))) {
            PlaceEditor(
                place.copy(lat = Double.NaN, lng = Double.NaN), false, null, { _, _ -> }, null, {},
                photos = state.photosAt("p1").map { it.value },
            )
        }
        both("lugar-formulario")
    }

    @Test
    fun `place form without a position, large text`() {
        show(1.5f, Fixed(null)) {
            PlaceEditor(state.places.first().value.copy(lat = Double.NaN, lng = Double.NaN), false, null, { _, _ -> }, null, {})
        }
        both("lugar-sin-ubicacion-letra")
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h1100dp-xhdpi")
    fun `diary with the photos of a place`() {
        show { TripScaffold(Tab.DIARY, {}) { DiaryScreen(state, "2026-10-10", DiaryActions()) } }
        both("lugar-diario")
    }

    private val days = SampleData.state.days

    private fun asked(count: Int) = state.photos.take(count).map {
        AskedPhoto(it.id, Photo(it.value.mediaId, "ana", it.value.takenAt, "2026-10-10", width = 800, height = 600), "2019-05-03")
    }

    @Test
    fun `the question about one photo`() {
        show { PhotoDayQuestion(asked(1), days, {}, {}) }
        both("dia-foto", screen = true)
    }

    @Test
    fun `the question about several photos`() {
        show { PhotoDayQuestion(asked(3), days, {}, {}) }
        both("dia-varias", screen = true)
    }

    @Test
    @Config(fontScale = 1.5f)
    fun `the question one by one, large text`() {
        show { PhotoDayQuestion(asked(3), days, {}, {}) }
        compose.onNodeWithText("Una a una").performClick()
        both("dia-una-a-una-letra", screen = true)
    }
}
