package com.cortins.carlostravels.regression

import android.app.Instrumentation
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Parcel
import android.provider.Settings
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.view.WindowCompat
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.CarlosTravelsApp
import com.cortins.carlostravels.MainActivity
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The first screens, the family and a whole visit, on phones set up in ways the design did not draw. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EdgeCaseScreensTest {
    /** Before the activity exists: the app reads it when it starts. */
    @get:Rule(order = 0)
    val phone = object : TestWatcher() {
        override fun starting(description: Description) {
            if ("motion removed" in description.methodName) {
                val resolver = ApplicationProvider.getApplicationContext<CarlosTravelsApp>().contentResolver
                Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            }
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val container get() = (compose.activity.application as CarlosTravelsApp).container

    private fun has(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun await(text: String) = compose.waitUntil(10_000) { has(text) }

    private fun tap(text: String) = compose.onAllNodesWithText(text).onFirst().performClick()

    private fun reach(text: String) = compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()

    private fun type(label: String, value: String) =
        compose.onNode(hasSetTextAction() and hasText(label, substring = true)).performScrollTo().performTextInput(value)

    private fun shot(name: String, node: SemanticsNodeInteraction = compose.onRoot()): File {
        val file = File("${System.getProperty("shotsDir")}/limite-$name.png")
        node.captureRoboImage(file.path)
        return file
    }

    /** From the first screen to an invitation on display, saying what each screen must still offer. */
    private fun firstVisit(name: String, person: String = "Maximiliano Alejandro de Todos") {
        await("Empezar")
        shot("$name-bienvenida")
        type("Tu nombre", person)
        reach("Empezar").performClick()
        await("Crear un grupo")
        shot("$name-familia")
        reach("Ahora no")
        reach("Crear un grupo").performClick()
        compose.waitForIdle()
        shot("$name-familia-crear")
    }

    @Test
    @Config(sdk = [36], qualifiers = "es-rES-w320dp-h480dp-xhdpi", fontScale = 2f)
    fun `the first screens and the family fit a small screen with the largest letters`() = firstVisit("pequeno-letra-2")

    @Test
    @Config(sdk = [36], qualifiers = "es-rES-w411dp-h380dp-xhdpi")
    fun `the first screens and the family fit half a screen`() = firstVisit("media-pantalla")

    private fun dark(file: File, x: Float, y: Float): Boolean {
        val image = BitmapFactory.decodeFile(file.path)
        val pixel = image.getPixel((image.width * x).toInt(), (image.height * y).toInt())
        val dark = listOf(pixel shr 16 and 0xff, pixel shr 8 and 0xff, pixel and 0xff).all { it < 0x60 }
        image.recycle()
        return dark
    }

    @Test
    @Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-night-xhdpi")
    fun `a phone in dark mode gets the dark notebook, bars and dialogs included`() {
        firstVisit("oscuro", "Ana")
        val window = compose.activity.window
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        // White icons over the dark paper, not dark ones that would vanish.
        assertFalse(bars.isAppearanceLightStatusBars)
        assertFalse(bars.isAppearanceLightNavigationBars)
        assertTrue(dark(shot("oscuro-fondo"), 0.02f, 0.5f))

        compose.onNodeWithContentDescription("Cerrar").performClick()
        await("Nuevo viaje")
        tap("Nuevo viaje")
        type("Nombre del viaje", "Lisboa")
        assertTrue(dark(shot("oscuro-formulario"), 0.02f, 0.5f))
        compose.onNodeWithContentDescription("Cerrar").performClick()
        await("¿Descartar los cambios?")
        val dialog = shot("oscuro-dialogo", compose.onNode(isDialog()))
        // The card of the dialog, over the dimmed screen.
        assertTrue(dark(dialog, 0.5f, 0.5f))
    }

    @Test
    fun `with motion removed in the system a whole visit works`() {
        assertEquals(0f, Settings.Global.getFloat(compose.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f))
        firstVisit("sin-movimiento", "Ana")
        compose.onNodeWithContentDescription("Cerrar").performClick()
        await("Nuevo viaje")
        tap("Nuevo viaje")
        type("Nombre del viaje", "Lisboa")
        reach("Guardar").performClick()
        await("Página en blanco")
        tap("Añadir al diario")
        await("Nota")
        tap("Nota")
        type("¿Qué ha pasado?", "sin moverse")
        reach("Guardar").performClick()
        await("Nota de Ana")
        // The map itself needs a phone.
        for (tab in listOf("Gastos", "Recuerdo", "Diario")) {
            tap(tab)
            compose.waitForIdle()
        }
        assertTrue(has("sin moverse"))
        val state = runBlocking { container.repository.tripStateNow(container.repository.tripList().single().id)!! }
        assertEquals("sin moverse", state.notes.single().value.text)
    }

    @Test
    fun `what a form holds when the system puts the app away is far below what the system accepts`() {
        firstVisit("estado", "Ana")
        compose.onNodeWithContentDescription("Cerrar").performClick()
        await("Nuevo viaje")
        tap("Nuevo viaje")
        type("Nombre del viaje", "Lisboa")
        reach("Guardar").performClick()
        await("Página en blanco")
        tap("Añadir al diario")
        await("Nota")
        tap("Nota")
        // Pasting a whole book: the field keeps what a note may hold.
        type("¿Qué ha pasado?", "palabras y más palabras 🌊 ".repeat(40_000))
        compose.waitForIdle()
        val saved = Bundle()
        compose.runOnUiThread { Instrumentation().callActivityOnSaveInstanceState(compose.activity, saved) }
        val parcel = Parcel.obtain()
        saved.writeToParcel(parcel, 0)
        val bytes = parcel.dataSize()
        parcel.recycle()
        println("STATE saved state of a full note form: $bytes bytes")
        // The system refuses about 1 MB for everything an app sends at once; half of that already closes it.
        assertTrue("$bytes", bytes in 1..100_000)
    }
}
