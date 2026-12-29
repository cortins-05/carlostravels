package com.cortins.carlostravels.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.ReceiptItem
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.edit.ExpenseEditor
import com.cortins.carlostravels.ui.edit.IncomingLines
import com.cortins.carlostravels.ui.edit.Prefill
import com.cortins.carlostravels.ui.expenses.ExpensesActions
import com.cortins.carlostravels.ui.expenses.ExpensesScreen
import com.cortins.carlostravels.ui.expenses.ReaderUi
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.cortins.carlostravels.ui.trip.Tab
import com.cortins.carlostravels.ui.trip.TripScaffold
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinesTest {
    @get:Rule
    val compose = createComposeRule()

    private val everyone = listOf("ana", "marta", "luis", "pablo")
    private val ticket = listOf(
        ReceiptItem("1", "Bacalhau à Brás", "2", 2700, Category.FOOD),
        ReceiptItem("2", "Vinho verde", amountMinor = 950),
        ReceiptItem("3", "Sumo de laranja", amountMinor = 320),
        ReceiptItem("4", "Pastel de nata", "4", 520),
        ReceiptItem("5", "Descuento", amountMinor = -200),
        ReceiptItem("6", "??", amountMinor = 0),
    )
    private val blank = Expense(
        "ana", "ana", "Casa Piriquita", 4520, "EUR", "1", Category.FOOD, "2026-10-11", everyone,
    )
    private var saved: Expense? = null
    private var incoming by mutableStateOf<IncomingLines?>(null)

    private fun editor(initial: Expense = blank, fontScale: Float = 1f, looking: Boolean = false):
        @androidx.compose.runtime.Composable () -> Unit = {
        val density = LocalDensity.current
        CarlosTravelsTheme {
            CompositionLocalProvider(
                LocalMedia provides SampleMedia(ApplicationProvider.getApplicationContext()),
                LocalDensity provides Density(density.density, fontScale),
            ) {
                ExpenseEditor(
                    SampleData.state, initial, "Confirmar ticket", Prefill.AI_PROPOSAL, hint = null,
                    lookingForHint = false, alreadyConfirmed = false, onSave = { saved = it }, onDelete = null,
                    onDiscardReceipt = null, onClose = {}, incomingLines = incoming, lookingForLines = looking,
                )
            }
        }
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label, substring = true))
    private fun tap(text: String) =
        compose.onNodeWithText(text, substring = true).performScrollTo().performClick()
    private fun shown(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun save() = compose.onNodeWithText("Guardar").performScrollTo()

    private fun shoot(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("${System.getProperty("shotsDir")}/$name.png")
    }

    @Test
    fun `saving with only the total needs nothing else`() {
        compose.setContent(editor())
        save().performClick()
        assertEquals(4520L, saved?.amountMinor)
        assertNull(saved?.items)
    }

    @Test
    fun `lines read from the ticket are saved without opening them`() {
        compose.setContent(editor(blank.copy(items = ticket)))
        assertEquals(false, shown("Bacalhau"))
        save().performClick()
        assertEquals(ticket, saved?.items)
    }

    @Test
    fun `lines can be added, edited, assigned and deleted`() {
        compose.setContent(editor())
        tap("Añadir desglose")
        tap("Añadir línea")
        field("Qué es").performScrollTo().performTextInput("Cerveza")
        field("Importe de la línea").performScrollTo().performTextInput("6,50")
        // Who had it: everyone by default, then without Marta.
        compose.onAllNodesWithText("Marta")[0].performScrollTo().performClick()
        tap("Listo")
        tap("Añadir línea")
        field("Qué es").performScrollTo().performTextInput("Vale")
        field("Importe de la línea").performScrollTo().performTextInput("1")
        tap("Es un descuento")
        tap("Listo")
        assertEquals(true, shown("Sin desglosar"))
        save().performClick()
        assertEquals(listOf(650L, -100L), saved?.items?.map { it.amountMinor })
        assertEquals(listOf("ana", "luis", "pablo"), saved?.items?.first()?.participantIds)
        assertNull(saved?.items?.last()?.participantIds)
        assertEquals(4520L, saved?.amountMinor)

        tap("Cerveza")
        tap("Borrar línea")
        save().performClick()
        assertEquals(listOf("Vale"), saved?.items?.map { it.name })
    }

    @Test
    fun `a line without a readable amount stops the save until fixed or deleted`() {
        compose.setContent(editor(blank.copy(items = ticket)))
        tap("Ver desglose")
        tap("Vinho verde")
        field("Importe de la línea").performScrollTo().performTextReplacement("nueve")
        save().assertIsNotEnabled()
        assertEquals(true, shown("complétala o bórrala"))
    }

    @Test
    fun `lines being edited survive rotation`() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent(editor(blank.copy(items = ticket)))
        tap("Ver desglose")
        tap("Vinho verde")
        field("Qué es").performScrollTo().performTextReplacement("Vinho tinto")
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        // Still open, on the same line.
        field("Qué es").assertExists()
        save().performClick()
        assertEquals("Vinho tinto", saved?.items?.get(1)?.name)
    }

    @Test
    fun `lines that arrive late fill an untouched ticket only`() {
        compose.setContent(editor(looking = true))
        assertEquals(true, shown("Leyendo las líneas"))
        compose.runOnIdle { incoming = IncomingLines("EUR", ticket.take(2)) }
        compose.waitForIdle()
        save().performClick()
        assertEquals(ticket.take(2), saved?.items)
    }

    @Test
    fun `late lines never replace what the person wrote, `() {
        compose.setContent(editor())
        tap("Añadir desglose")
        tap("Añadir línea")
        field("Qué es").performScrollTo().performTextInput("Mío")
        field("Importe de la línea").performScrollTo().performTextInput("2")
        compose.runOnIdle { incoming = IncomingLines("EUR", ticket) }
        compose.waitForIdle()
        save().performClick()
        assertEquals(listOf("Mío"), saved?.items?.map { it.name })
    }

    @Test
    fun `changing the currency keeps the figures and adjusts the decimals`() {
        compose.setContent(editor(blank.copy(items = ticket.take(2))))
        tap("JPY")
        field("Cambio").performScrollTo().performTextInput("0,006")
        field("Importe").performScrollTo().performTextReplacement("4520")
        save().performClick()
        assertEquals(listOf(27L, 10L), saved?.items?.map { it.amountMinor })
    }

    @Test
    fun `an expense without lines offers to add them`() {
        compose.setContent(editor())
        assertEquals(true, shown("Añadir desglose"))
    }

    @Test
    fun `each line is a large target with a label for the screen reader`() {
        compose.setContent(editor(blank.copy(items = ticket)))
        tap("Ver desglose")
        compose.onNode(
            SemanticsMatcher("edit line") {
                it.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == "cambiar la línea y quién la tomó"
            } and hasText("Vinho verde"),
        ).assertHeightIsAtLeast(48.dp)
        assertEquals(6, compose.onAllNodesWithContentDescription("Entre todos").fetchSemanticsNodes().size)
    }

    @Test
    fun `screenshot ticket closed`() {
        compose.setContent(editor(blank.copy(items = ticket)))
        compose.onNodeWithText("Ver desglose", substring = true).performScrollTo()
        shoot("desglose-cerrado")
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h1500dp-xhdpi")
    fun `screenshot ticket open`() {
        compose.setContent(editor(blank.copy(items = ticket)))
        tap("Ver desglose")
        shoot("desglose-abierto")
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h1900dp-xhdpi")
    fun `screenshot line open`() {
        compose.setContent(editor(blank.copy(items = ticket.take(2))))
        tap("Ver desglose")
        tap("Vinho verde")
        compose.onAllNodesWithText("Marta")[0].performClick()
        shoot("desglose-linea")
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h2400dp-xhdpi")
    fun `screenshot large letters`() {
        compose.setContent(editor(blank.copy(items = ticket), fontScale = 2f))
        tap("Ver desglose")
        shoot("desglose-letra-2")
    }

    private fun expenses(fontScale: Float) {
        val lines = listOf(
            ReceiptItem("1", "Bacalhau", amountMinor = 4200, participantIds = listOf("ana", "luis")),
            ReceiptItem("2", "Recuerdos", amountMinor = 2400, category = Category.SHOPPING),
        )
        val state = SampleData.state.copy(
            expenses = SampleData.state.expenses.map {
                if (it.id == "e2") it.copy(value = it.value.copy(items = lines)) else it
            },
        )
        compose.setContent {
            val density = LocalDensity.current
            CarlosTravelsTheme {
                CompositionLocalProvider(
                    LocalMedia provides SampleMedia(ApplicationProvider.getApplicationContext()),
                    LocalDensity provides Density(density.density, fontScale),
                ) {
                    TripScaffold(Tab.EXPENSES, {}) { ExpensesScreen(state, ReaderUi(), ExpensesActions()) }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h1700dp-xhdpi")
    fun `screenshot totals by category and person`() {
        expenses(1f)
        compose.onNodeWithText("Por categoría").assertExists()
        compose.onNodeWithText("Por persona").assertExists()
        // A line was shared by two: there is no single figure per person any more.
        assertEquals(false, shown("por persona"))
        shoot("gastos-totales")
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h2800dp-xhdpi")
    fun `screenshot totals with large letters`() {
        expenses(2f)
        shoot("gastos-totales-letra-2")
    }
}
