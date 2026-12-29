package com.cortins.carlostravels.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.KnownRate
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.ReceiptProposal
import com.cortins.carlostravels.receipts.ReadingNote
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.edit.ExpenseEditor
import com.cortins.carlostravels.ui.edit.Prefill
import com.cortins.carlostravels.ui.edit.expenseFrom
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the form of a ticket shows of what was read and what was not, and the rate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h1900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TicketFormTest {
    @get:Rule
    val compose = createComposeRule()

    private var state = SampleData.state
    private val blank = Expense(
        "ana", "ana", "", 0, "", "", Category.OTHER, "2026-10-10", listOf("ana", "marta"), receiptMediaId = "m",
    )
    private var saved: Expense? = null
    private val asked = mutableListOf<String>()
    private var dark by mutableStateOf(false)

    private val slip = ReceiptProposal(
        "上海日泊酒店管理有限公司", "2026-10-11", 38000, "CNY", Category.LODGING,
    )

    private fun form(
        reading: ReceiptProposal,
        note: ReadingNote? = null,
        rate: KnownRate? = KnownRate("0.14013", "2026-10-09"),
    ) {
        val media = SampleMedia(ApplicationProvider.getApplicationContext<Context>())
        compose.setContent {
            CarlosTravelsTheme(dark) {
                CompositionLocalProvider(LocalMedia provides media) {
                    ExpenseEditor(
                        state, expenseFrom(blank, reading, state.trip.value.baseCurrency), "Confirmar ticket", Prefill.AI_PROPOSAL,
                        hint = null, lookingForHint = false, alreadyConfirmed = false,
                        onSave = { saved = it }, onDelete = null, onDiscardReceipt = null, onClose = {},
                        reading = reading, note = note,
                        rates = { day, from, to -> asked += "$day $from $to"; rate },
                    )
                }
            }
        }
    }

    private fun unread() = compose.onAllNodesWithText("Revisar:", substring = true).fetchSemanticsNodes().size

    private fun save() = compose.onNodeWithText("Guardar").performScrollTo().performClick()

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label, substring = true))

    @Test
    fun `everything read comes filled, with the rate of that day`() {
        form(slip, ReadingNote(ReadingNote.Kind.MODEL))
        assertEquals(0, unread())
        compose.onNodeWithText("Leído por la IA del móvil").assertExists()
        compose.onNodeWithText("Cambio del 9 oct · 380,00 CNY = 53,25", substring = true).assertExists()
        assertEquals(listOf("2026-10-11 CNY EUR"), asked)
        val folder = System.getProperty("shotsDir")
        compose.onRoot().captureRoboImage("$folder/ticket-chino-claro.png")
        dark = true
        compose.onRoot().captureRoboImage("$folder/ticket-chino-oscuro.png")
        save()
        assertEquals("0.14013", saved!!.rateToBase)
        assertEquals("CNY", saved!!.currency)
        assertEquals(38000L, saved!!.amountMinor)
    }

    @Test
    fun `what was not read is marked, and no currency is assumed`() {
        form(ReceiptProposal(), ReadingNote(ReadingNote.Kind.BASIC, "respuesta sin importe"))
        // Concept, amount, currency, category and day.
        assertEquals(5, unread())
        compose.onNodeWithText("La IA no pudo leerlo; lo ha rellenado el lector básico").performClick()
        compose.onNodeWithText("Motivo técnico: respuesta sin importe").assertExists()
        field("Concepto").performTextInput("Algo")
        field("Importe").performTextInput("10")
        assertEquals(3, unread())
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        assertEquals(null, saved)
        compose.onRoot().captureRoboImage("${System.getProperty("shotsDir")}/ticket-sin-leer-claro.png")
        compose.onAllNodesWithText("EUR")[0].performScrollTo().performClick()
        save()
        assertEquals("EUR", saved!!.currency)
    }

    @Test
    fun `a rate typed by the person is never replaced`() {
        form(slip)
        field("vale 1 CNY").performScrollTo().performTextClearance()
        field("vale 1 CNY").performTextInput("0,2")
        compose.onNodeWithText("Cambio del", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Cambiar día").performScrollTo().performClick()
        compose.onNodeWithText("sáb", substring = true, ignoreCase = true).performClick()
        save()
        assertEquals("0.2", saved!!.rateToBase)
    }

    @Test
    fun `without any rate it is left to be typed`() {
        form(slip, rate = null)
        save()
        assertEquals(null, saved)
        field("vale 1 CNY").performScrollTo().performTextInput("0,14")
        save()
        assertEquals("0.14", saved!!.rateToBase)
    }

    @Test
    fun `two different totals ask to be looked at`() {
        form(slip.copy(doubtfulTotal = true))
        compose.onNodeWithText("Revisar: en el ticket se leen importes distintos").assertExists()
    }

    @Test
    fun `without a currency the total keeps the decimals it was read with`() {
        val trip = state.trip
        state = state.copy(trip = trip.copy(value = trip.value.copy(baseCurrency = "JPY")))
        // Counted in the trip's currency, which has no decimals.
        form(ReceiptProposal("Bar", "2026-10-11", 1500))
        compose.onAllNodesWithText("JPY")[0].performScrollTo().performClick()
        save()
        assertEquals("JPY", saved!!.currency)
        assertEquals(1500L, saved!!.amountMinor)
    }
}
