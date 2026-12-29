package com.cortins.carlostravels.ui

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import com.cortins.carlostravels.domain.Place
import com.cortins.carlostravels.ui.edit.PlaceEditor
import com.cortins.carlostravels.ui.map.CurrentLocation
import com.cortins.carlostravels.ui.map.GeoPoint
import com.cortins.carlostravels.ui.map.LocalCurrentLocation
import com.cortins.carlostravels.ui.map.LocalMapRenderer
import com.cortins.carlostravels.ui.map.MapRenderer
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaceLocationTest {
    @get:Rule
    val compose = createComposeRule()

    /** Answers when the test says, so that things can happen while it searches. */
    private class FakeLocation(var granted: Boolean) : CurrentLocation {
        val answer = CompletableDeferred<GeoPoint?>()
        var searches = 0
        override fun allowed() = granted
        override suspend fun find(): GeoPoint? {
            searches++
            return answer.await()
        }
    }

    private var asked = 0
    private var allow = false
    private var saved: Place? = null
    private var closed = false

    private val registry = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                asked++
                @Suppress("UNCHECKED_CAST")
                val permissions = input as Array<String>
                dispatchResult(requestCode, permissions.associateWith { allow } as O)
            }
        }
    }

    private fun show(location: FakeLocation, initial: Place = blank, editing: Boolean = false) {
        compose.setContent {
            CarlosTravelsTheme {
                CompositionLocalProvider(
                    LocalCurrentLocation provides location,
                    LocalActivityResultRegistryOwner provides registry,
                    LocalMapRenderer provides MapRenderer { _, modifier -> Box(modifier) },
                ) {
                    PlaceEditor(initial, editing, null, { place, _ -> saved = place }, null, { closed = true })
                }
            }
        }
        compose.waitForIdle()
    }

    private val blank = Place("ana", "", Double.NaN, Double.NaN, 0, "2026-10-10")

    private fun has(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun answer(location: FakeLocation, point: GeoPoint?) {
        location.answer.complete(point)
        compose.waitForIdle()
    }

    private fun type(label: String, value: String) =
        compose.onNode(hasSetTextAction() and hasText(label, substring = true)).performScrollTo().performTextInput(value)

    private fun save() {
        type("Nombre del lugar", "Mirador")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun pickOnMap(button: String, coordinates: String) {
        compose.onNodeWithText(button).performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput(coordinates)
        compose.onNodeWithText("Usar este punto").performClick()
        compose.waitForIdle()
    }

    @Test
    fun `allowed fills in where the phone is, and leaving untouched asks nothing`() {
        val location = FakeLocation(granted = false)
        allow = true
        show(location)
        assertEquals(1, asked)
        assert(has("Buscando tu ubicación"))
        answer(location, GeoPoint(38.7, -9.1))
        assert(has("Tu ubicación actual: 38.700000, -9.100000"))
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Cerrar")).performClick()
        compose.waitForIdle()
        assert(closed)
    }

    @Test
    fun `the suggested point is saved, and can be changed on the map`() {
        val location = FakeLocation(granted = true)
        show(location)
        assertEquals(0, asked)
        answer(location, GeoPoint(38.7, -9.1))
        pickOnMap("Cambiar el punto", "40.0, -3.0")
        save()
        assertEquals(40.0, saved!!.lat, 0.0)
    }

    @Test
    fun `refused says so and the map still works`() {
        val location = FakeLocation(granted = false)
        show(location)
        assert(has("Sin permiso de ubicación"))
        assertEquals(0, location.searches)
        pickOnMap("Marcar en el mapa", "40.0, -3.0")
        save()
        assertEquals(-3.0, saved!!.lng, 0.0)
    }

    @Test
    fun `no fix says so and the map still works`() {
        val location = FakeLocation(granted = true)
        show(location)
        answer(location, null)
        assert(has("No se ha podido saber dónde estás"))
        pickOnMap("Marcar en el mapa", "40.0, -3.0")
        save()
        assertEquals(40.0, saved!!.lat, 0.0)
    }

    @Test
    fun `a point chosen while it searches wins`() {
        val location = FakeLocation(granted = true)
        show(location)
        pickOnMap("Marcar en el mapa", "40.0, -3.0")
        answer(location, GeoPoint(38.7, -9.1))
        save()
        assertEquals(40.0, saved!!.lat, 0.0)
    }

    @Test
    fun `an answer arriving with the map open waits, and fills in only if nothing is chosen`() {
        val location = FakeLocation(granted = true)
        show(location)
        compose.onNodeWithText("Marcar en el mapa").performScrollTo().performClick()
        answer(location, GeoPoint(38.7, -9.1))
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Cerrar")).performClick()
        compose.waitForIdle()
        save()
        assertEquals(38.7, saved!!.lat, 0.0)
    }

    @Test
    fun `editing never moves the point unless asked to`() {
        val location = FakeLocation(granted = true)
        show(location, blank.copy(name = "Torre", lat = 1.0, lng = 2.0), editing = true)
        assertEquals(0, location.searches)
        assertEquals(0, asked)
        compose.onNodeWithText("Usar mi ubicación actual").performScrollTo().performClick()
        answer(location, GeoPoint(38.7, -9.1))
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        assertEquals(38.7, saved!!.lat, 0.0)
    }
}
