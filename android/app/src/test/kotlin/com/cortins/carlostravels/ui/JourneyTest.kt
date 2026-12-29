package com.cortins.carlostravels.ui

import android.content.Intent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.net.toUri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.CarlosTravelsApp
import com.cortins.carlostravels.MainActivity
import com.cortins.carlostravels.data.Change
import com.cortins.carlostravels.data.Profile
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Member
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real activity and database: edit, delete, rotate and empty screens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JourneyTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<CarlosTravelsApp>()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun profile() = app.container.settings.saveProfile(Profile("Ana", "#0B5D53"))

    @After
    fun close() {
        scenario?.close()
    }

    private fun launch(intent: Intent = Intent(app, MainActivity::class.java)) {
        scenario = ActivityScenario.launch(intent)
    }

    private fun rotate() {
        scenario!!.recreate()
        compose.waitForIdle()
    }

    private fun count(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
    private fun await(text: String) = compose.waitUntil(10_000) { count(text) > 0 }
    private fun gone(text: String) = compose.waitUntil(10_000) { count(text) == 0 }
    private fun tap(text: String) = compose.onAllNodesWithText(text).onFirst().performClick()
    private fun press(text: String) = compose.onAllNodesWithText(text).onFirst().performScrollTo().performClick()
    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label, substring = true))
    private fun type(label: String, value: String) = field(label).performScrollTo().performTextInput(value)
    private fun icon(description: String) =
        compose.onAllNodesWithContentDescription(description).onFirst().performClick()

    private fun seed(note: Boolean = false) = runBlocking {
        val today = LocalDate.now().toString()
        val changes = mutableListOf(
            Change.put(EntityType.TRIP, "t", "t", Trip("Oporto", today, today, "EUR")),
            Change.put(EntityType.MEMBER, "t", "m", Member("Ana", "#0B5D53")),
        )
        if (note) changes += Change.put(EntityType.NOTE, "t", "n", Note("m", "Texto inicial", 1, today))
        app.container.repository.write(changes)
    }

    private fun state(): TripState? = runBlocking { app.container.repository.tripStateNow("t") }

    private fun stored(condition: (TripState?) -> Boolean) = compose.waitUntil(10_000) { condition(state()) }

    private fun openTrip() {
        await("Oporto")
        tap("Oporto")
    }

    @Test
    fun `empty screens say what to do`() {
        launch()
        await("Todavía no hay viajes")
        seed()
        openTrip()
        await("Página en blanco")
        tap("Gastos")
        await("Todavía no hay gastos")
        tap("Recuerdo")
        await("aquí aparecerá vuestro collage")
    }

    @Test
    fun `a note is edited, then deleted only after confirming`() {
        seed(note = true)
        launch()
        openTrip()
        await("Texto inicial")
        press("Texto inicial")
        await("Editar nota")
        field("¿Qué ha pasado?").performTextClearance()
        type("¿Qué ha pasado?", "Texto nuevo")
        press("Guardar")
        stored { it!!.notes.single().value.text == "Texto nuevo" }
        // The form closes a moment after the data is stored, and until then the same words
        // are in its field: tapping them there would open nothing.
        gone("Editar nota")
        await("Texto nuevo")

        press("Texto nuevo")
        await("Editar nota")
        icon("Borrar")
        await("¿Borrar?")
        tap("Cancelar")
        gone("¿Borrar?")
        assertEquals(1, state()!!.notes.size)

        icon("Borrar")
        await("¿Borrar?")
        compose.onAllNodesWithText("Borrar").onLast().performClick()
        await("Página en blanco")
        stored { it!!.notes.isEmpty() }
    }

    @Test
    fun `an expense is edited and deleted`() {
        seed()
        launch()
        openTrip()
        await("Gastos")
        tap("Gastos")
        await("Apuntar a mano")
        press("Apuntar a mano")
        type("Concepto", "Cena")
        type("Importe", "24,50")
        press("Guardar")
        stored { it!!.expenses.singleOrNull()?.value?.amountMinor == 2450L }

        gone("Nuevo gasto")
        await("Cena")
        compose.onAllNodesWithText("Cena", substring = true).onFirst().performScrollTo().performClick()
        await("Editar gasto")
        field("Importe").performTextClearance()
        type("Importe", "30")
        press("Guardar")
        stored { it!!.expenses.singleOrNull()?.value?.amountMinor == 3000L }

        gone("Editar gasto")
        await("Cena")
        compose.onAllNodesWithText("Cena", substring = true).onFirst().performScrollTo().performClick()
        await("Editar gasto")
        icon("Borrar")
        await("¿Borrar?")
        compose.onAllNodesWithText("Borrar").onLast().performClick()
        await("Todavía no hay gastos")
        stored { it!!.expenses.isEmpty() }
    }

    @Test
    fun `deleting a trip asks first and returns to the list`() {
        seed(note = true)
        launch()
        openTrip()
        await("Texto inicial")
        icon("Editar viaje")
        await("Quién viaja")
        icon("Borrar")
        await("todo lo que contiene")
        compose.onAllNodesWithText("Borrar").onLast().performClick()
        await("Todavía no hay viajes")
        assertNull(state())
    }

    @Test
    fun `half filled forms survive rotation`() {
        launch()
        await("Nuevo viaje")
        tap("Nuevo viaje")
        type("Nombre del viaje", "Sevilla")
        // A companion typed but not added yet.
        compose.onAllNodes(hasSetTextAction() and hasText("Nombre")).onLast().performScrollTo().performTextInput("Marta")
        rotate()
        await("Sevilla")
        press("Guardar")
        await("Página en blanco")
        compose.waitUntil(10_000) {
            val trip = runBlocking { app.container.repository.tripList() }.singleOrNull() ?: return@waitUntil false
            runBlocking { app.container.repository.tripStateNow(trip.id) }!!.members.map { it.value.name } ==
                listOf("Ana", "Marta")
        }

        tap("Añadir al diario")
        await("Nota")
        tap("Nota")
        type("¿Qué ha pasado?", "A medias")
        rotate()
        await("A medias")
        press("Guardar")
        await("A medias")
        compose.waitUntil(10_000) {
            runBlocking { app.container.repository.tripList() }.singleOrNull()?.value?.name == "Sevilla"
        }
    }

    private val link = "carlostravels://unirse?v=1&f=3f2b8c1a-9d4e-4a6b-8c2f-1e5d7a9b0c3d&n=Casa"
    private fun invitation() = Intent(Intent.ACTION_VIEW, link.toUri()).setClass(app, MainActivity::class.java)

    @Test
    fun `an invitation still asks after rotation and cancelling it is final`() {
        launch(invitation())
        await("¿Unirte a la familia «Casa»?")
        rotate()
        await("¿Unirte a la familia «Casa»?")
        assertNull(app.container.settings.groups.value.firstOrNull())
        press("Cancelar")
        gone("¿Unirte")
        rotate()
        assertEquals(0, count("¿Unirte"))
        assertNull(app.container.settings.groups.value.firstOrNull())
        assertNull(app.container.invitation.value)
    }

    @Test
    fun `saying yes joins the family`() {
        launch(invitation())
        await("¿Unirte a la familia «Casa»?")
        press("Unirme")
        await("Crear un grupo")
        assertEquals("Casa", app.container.settings.groups.value.single().name)
    }
}
