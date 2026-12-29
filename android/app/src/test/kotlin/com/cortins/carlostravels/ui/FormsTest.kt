package com.cortins.carlostravels.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.ReceiptProposal
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.edit.ExpenseEditor
import com.cortins.carlostravels.ui.edit.Prefill
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExpenseFormTest {
    @get:Rule
    val compose = createComposeRule()

    private val blank = Expense(
        "ana", "ana", "", 0, "EUR", "1", Category.OTHER, "2026-10-09", listOf("ana", "marta", "luis", "pablo"),
    )
    private var saved: Expense? = null
    private var hint by mutableStateOf<ReceiptProposal?>(null)

    private fun editor(alreadyConfirmed: Boolean = false, prefill: Prefill = Prefill.NONE): @androidx.compose.runtime.Composable () -> Unit = {
        CarlosTravelsTheme {
            CompositionLocalProvider(LocalMedia provides SampleMedia(ApplicationProvider.getApplicationContext())) {
                ExpenseEditor(
                    SampleData.state, blank, "Nuevo gasto", prefill, hint, lookingForHint = false,
                    alreadyConfirmed = alreadyConfirmed, onSave = { saved = it }, onDelete = null,
                    onDiscardReceipt = null, onClose = {},
                )
            }
        }
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label, substring = true))
    private fun chip(text: String) = compose.onAllNodesWithText(text)[0]
    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    @Test
    fun `saving a ticket already confirmed asks first and cancelling saves nothing`() {
        compose.setContent(editor(alreadyConfirmed = true))
        field("Concepto").performTextInput("Cena")
        field("Importe").performTextInput("10")
        tap("Guardar")
        compose.onNodeWithText("Este ticket ya está apuntado").assertExists()
        compose.onNodeWithText("Cancelar").performClick()
        assertNull(saved)
        tap("Guardar")
        compose.onNodeWithText("Guardar de todos modos").performClick()
        assertEquals(1000L, saved?.amountMinor)
    }

    @Test
    fun `an amount that cannot be understood cannot be saved`() {
        compose.setContent(editor())
        field("Concepto").performTextInput("Cena")
        for (text in listOf("0", "-4", "doce", "12,505", "1.2.3")) {
            field("Importe").performScrollTo().performTextReplacement(text)
            compose.onNodeWithText("Guardar").performScrollTo().assertIsNotEnabled()
        }
    }

    @Test
    fun `a half filled expense survives rotation`() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent(editor())
        field("Concepto").performTextInput("Museo")
        field("Importe").performTextInput("1.234,5")
        chip("Actividades").performScrollTo().performClick()
        compose.onAllNodesWithText("Marta")[0].performScrollTo().performClick()
        compose.onAllNodesWithText("Luis")[1].performScrollTo().performClick()

        restoration.emulateSavedInstanceStateRestore()

        tap("Guardar")
        assertEquals("Museo", saved?.title)
        assertEquals(123450L, saved?.amountMinor)
        assertEquals(Category.ACTIVITIES, saved?.category)
        assertEquals("marta", saved?.payerId)
        assertEquals(listOf("ana", "marta", "pablo"), saved?.participantIds)
    }

    @Test
    fun `text found in the photo later does not replace what the person already chose`() {
        compose.setContent(editor(prefill = Prefill.OCR_HINT))
        field("Concepto").performTextInput("Taxi")
        chip("Transporte").performScrollTo().performClick()
        compose.runOnIdle {
            hint = ReceiptProposal("Bar", "2026-10-11", 900, "EUR", Category.FOOD)
        }
        compose.waitForIdle()
        chip("Transporte").assertIsSelected()
        tap("Guardar")
        assertEquals("Taxi", saved?.title)
        assertEquals(900L, saved?.amountMinor)
        assertEquals(Category.TRANSPORT, saved?.category)
    }

    @Test
    fun `rotating a ticket form does not undo the corrections`() {
        // After rotation the photo is read again and the same hint arrives a second time.
        hint = ReceiptProposal("Bar", null, 900, "EUR", Category.FOOD)
        val restoration = StateRestorationTester(compose)
        restoration.setContent(editor(prefill = Prefill.OCR_HINT))
        compose.waitForIdle()
        chip("Compras").performScrollTo().performClick()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        tap("Guardar")
        assertEquals(Category.SHOPPING, saved?.category)
    }
}
