package com.cortins.carlostravels.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.CarlosTravelsApp
import com.cortins.carlostravels.MainActivity
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.ReceiptItem
import com.cortins.carlostravels.domain.Record
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.edit.ExpenseEditor
import com.cortins.carlostravels.ui.edit.Prefill
import com.cortins.carlostravels.ui.expenses.CategoriesScreen
import com.cortins.carlostravels.ui.expenses.ExpensesActions
import com.cortins.carlostravels.ui.expenses.ExpensesScreen
import com.cortins.carlostravels.ui.expenses.ReaderUi
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.cortins.carlostravels.ui.trips.TripDraft
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Making, proposing and putting away categories, through the whole app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CategoryFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val container get() = (compose.activity.application as CarlosTravelsApp).container

    private fun await(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun type(label: String, value: String) =
        compose.onNode(hasSetTextAction() and hasText(label, substring = true)).performScrollTo().performTextInput(value)

    private fun tap(text: String) = compose.onAllNodesWithText(text).onFirst().performScrollTo().performClick()

    private fun inDialog(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(isDialog()))

    private fun trips() = runBlocking { container.repository.tripList() }

    private fun state(index: Int = 0) =
        runBlocking { container.repository.tripStateNow(trips().sortedBy { it.value.startDate }[index].id)!! }

    @Test
    fun `created with its expense, put away and brought back, and copied to the next trip`() {
        type("Tu nombre", "Ana")
        tap("Empezar")
        await("Crear un grupo")
        tap("Crear un grupo")
        type("Nombre de la familia", "Casa")
        tap("Crear")
        await("Invitar")
        compose.onNodeWithContentDescription("Cerrar").performClick()
        await("Nuevo viaje")
        compose.onAllNodesWithText("Nuevo viaje").onFirst().performClick()
        type("Nombre del viaje", "Lisboa")
        tap("Guardar")
        await("Página en blanco")

        compose.onAllNodesWithText("Gastos").onFirst().performClick()
        await("Apuntar a mano")
        tap("Apuntar a mano")
        type("Concepto", "Imanes")
        type("Importe", "12")
        tap("Nueva")
        inDialog("Nombre de la categoría").performTextInput("Recuerdos")
        inDialog("Guardar").performClick()
        await("Nueva: Recuerdos")
        // Not before the expense that uses it.
        assertEquals(emptyList<Record<Category>>(), state().storedCategories)
        tap("Guardar")
        compose.waitUntil(10_000) { state().expenses.isNotEmpty() }
        val made = state().storedCategories.single()
        assertEquals("Recuerdos", made.value.name)
        assertEquals(made.id, state().expenses.single().value.category)

        await("Categorías")
        tap("Categorías")
        await("1 gasto o línea")
        tap("Recuerdos")
        inDialog("Borrar categoría").performScrollTo().performClick()
        await("pasa a otra categoría")
        inDialog("Borrar").performClick()
        await("Has borrado «Recuerdos»")
        compose.waitUntil(10_000) { state().categories.resolve(made.id) == Category.OTHER }
        // The expense is untouched: only what stands for its category changed.
        assertEquals(made.id, state().expenses.single().value.category)
        tap("Deshacer")
        compose.waitUntil(10_000) { state().categories.resolve(made.id) == made.id }

        // Change one of the six, then make the next trip.
        tap("Comida")
        inDialog("Comida").performTextClearance()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("Comer")
        inDialog("Guardar").performClick()
        compose.waitUntil(10_000) { state().categories[Category.FOOD].name == "Comer" }

        val first = state().trip.value
        val second = TripDraft("Oporto", "2027-03-01", "2027-03-02", "EUR", state().members.map {
            com.cortins.carlostravels.ui.trips.MemberDraft(null, it.value.name, it.value.color, true)
        })
        runBlocking { container.saveTrip(null, second, "a5a5a5a5-0000-4000-8000-000000000001") }
        val next = state(1)
        assertEquals("Lisboa", first.name)
        assertEquals("Comer", next.categories[Category.FOOD].name)
        val copied = next.storedCategories.single { it.id !in Category.all }
        assertEquals("Recuerdos", copied.value.name)
        assert(copied.id != made.id)
        // And the first trip keeps its own.
        assertEquals("Recuerdos", state().categories[made.id].name)
    }
}

/** What the reading proposes, and how the screens look. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h1900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CategoryProposalTest {
    @get:Rule
    val compose = createComposeRule()

    private var dark by mutableStateOf(false)
    private val pharmacy = Record(
        "c1", "t", Category("Souvenirs y regalos", "gift", "#3D6B2C"),
    )
    private val state = SampleData.state.copy(storedCategories = listOf(pharmacy))
    private val proposal = Expense(
        "ana", "ana", "Farmácia Central", 1850, "EUR", "1", Category.OTHER, "2026-10-11",
        listOf("ana", "marta"),
        items = listOf(
            ReceiptItem("1", "Protetor solar", "1", 1200),
            ReceiptItem("2", "Água", amountMinor = 150, category = Category.FOOD),
            ReceiptItem("3", "Íman", amountMinor = 500, suggestedCategory = "souvenirs y regalos"),
        ),
    )
    private var saved: Expense? = null
    private var created: Map<String, Category> = emptyMap()

    private fun show(fontScale: Float = 1f, content: @androidx.compose.runtime.Composable () -> Unit) {
        val media = SampleMedia(ApplicationProvider.getApplicationContext<Context>())
        compose.setContent {
            val density = LocalDensity.current
            CarlosTravelsTheme(dark) {
                CompositionLocalProvider(
                    LocalMedia provides media,
                    LocalDensity provides Density(density.density, fontScale),
                ) { content() }
            }
        }
    }

    private fun form(fontScale: Float = 1f) = show(fontScale) {
        ExpenseEditor(
            state, proposal, "Confirmar ticket", Prefill.AI_PROPOSAL, hint = null, lookingForHint = false,
            alreadyConfirmed = false, onSave = { saved = it }, onDelete = {}, onDiscardReceipt = null, onClose = {},
            suggestedCategory = "Farmacia", onCreate = { created = it },
        )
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

    @Test
    fun `the proposed category comes chosen and is made on saving`() {
        form()
        compose.onNodeWithText("Nueva: Farmacia").assertExists()
        compose.onNodeWithText("Ver desglose", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Íman", substring = true).performScrollTo().performClick()
        both("categorias-ticket")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        val (id, made) = created.entries.single().toPair()
        assertEquals("Farmacia", made.name)
        assertEquals(id, saved!!.category)
        // The line that named an existing one uses it, and nothing of the proposal is kept.
        assertEquals(listOf(null, Category.FOOD, "c1"), saved!!.items!!.map { it.category })
        assertEquals(listOf(null, null, null), saved!!.items!!.map { it.suggestedCategory })
    }

    @Test
    fun `a proposal can be renamed, or left for another one`() {
        form()
        compose.onNodeWithText("Nueva: Farmacia").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("Farmacia") and hasAnyAncestor(isDialog())).performTextClearance()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("Botica")
        compose.onNode(hasText("Guardar") and hasAnyAncestor(isDialog())).performClick()
        compose.onNodeWithText("Nueva: Botica").assertExists()
        compose.onAllNodesWithText("Compras").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        assertEquals(Category.SHOPPING, saved!!.category)
        assertEquals(emptyMap<String, Category>(), created)
    }

    @Test
    fun `a name already taken cannot be saved`() {
        show { CategoriesScreen(state, onSave = { _, category -> created = mapOf("x" to category) }, onClose = {}) }
        compose.onNodeWithText("Nueva").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("  TRANSPORTE ")
        compose.onNodeWithText("Ya hay una categoría con ese nombre").assertExists()
        compose.onNode(hasText("Guardar") and hasAnyAncestor(isDialog())).performClick()
        assertNull(created["x"])
    }

    @Test
    fun `the screen of categories`() {
        show { CategoriesScreen(state, { _, _ -> }, {}) }
        both("categorias-lista")
        compose.onNodeWithText("Souvenirs y regalos").performClick()
        both("categorias-editar", screen = true)
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h2600dp-xhdpi")
    fun `the screen of categories with letters twice the size`() {
        show(fontScale = 2f) { CategoriesScreen(state, { _, _ -> }, {}) }
        dark = true
        compose.onRoot().captureRoboImage("${System.getProperty("shotsDir")}/categorias-lista-letra-2.png")
        compose.onNodeWithText("Nueva").performScrollTo().performClick()
        compose.onNodeWithText("Nueva categoría").assertExists()
        compose.waitForIdle()
        captureScreenRoboImage("${System.getProperty("shotsDir")}/categorias-nueva-letra-2.png")
    }

    @Test
    fun `the way there from the expenses`() {
        show { ExpensesScreen(state, ReaderUi(), ExpensesActions()) }
        compose.onNodeWithText("Categorías").assertExists()
        both("categorias-gastos")
    }
}
