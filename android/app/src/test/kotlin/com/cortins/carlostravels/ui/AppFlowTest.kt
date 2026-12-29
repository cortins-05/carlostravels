package com.cortins.carlostravels.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.cortins.carlostravels.CarlosTravelsApp
import com.cortins.carlostravels.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real activity and database, first start to saved expense. The map tab needs its native library. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private fun await(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun awaitGone(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
    }

    private fun type(label: String, value: String) =
        compose.onNode(hasSetTextAction() and hasText(label, substring = true)).performScrollTo().performTextInput(value)

    private fun tap(text: String) = compose.onAllNodesWithText(text).onFirst().performClick()

    @Test
    fun `first run, new trip, a note and an expense`() {
        type("Tu nombre", "Ana")
        compose.onNodeWithText("Empezar").performScrollTo().performClick()

        // The first run offers the family.
        await("Crear un grupo")
        compose.onNodeWithText("Crear un grupo").performScrollTo().performClick()
        type("Nombre de la familia", "Casa")
        compose.onNodeWithText("Crear").performScrollTo().performClick()
        await("Invitar")
        compose.onNodeWithContentDescription("Cerrar").performClick()

        await("Nuevo viaje")
        tap("Nuevo viaje")
        type("Nombre del viaje", "Lisboa")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()

        await("Página en blanco")
        tap("Añadir al diario")
        await("Nota")
        tap("Nota")
        type("¿Qué ha pasado?", "Llegamos con sol")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        // The form closes only once the note is stored.
        awaitGone("Nueva nota")
        await("Llegamos con sol")

        tap("Gastos")
        await("Apuntar a mano")
        compose.onNodeWithText("Apuntar a mano").performScrollTo().performClick()
        type("Concepto", "Cena")
        type("Importe", "24,50")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        awaitGone("Nuevo gasto")
        await("24,50")
        compose.onAllNodesWithText("24,50", substring = true).onFirst().performScrollTo().assertIsDisplayed()

        tap("Recuerdo")
        await("Nuestro recuerdo")

        val container = (compose.activity.application as CarlosTravelsApp).container
        var written = 0
        compose.waitUntil(10_000) {
            written = kotlinx.coroutines.runBlocking { container.repository.outbox().size }
            written >= 4
        }
        // One trip, one member, one note, one expense: everything went through events.
        assertEquals(4, written)
    }
}
