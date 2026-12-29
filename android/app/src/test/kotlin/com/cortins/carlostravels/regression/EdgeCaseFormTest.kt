package com.cortins.carlostravels.regression

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.ui.SampleData
import com.cortins.carlostravels.ui.SampleMedia
import com.cortins.carlostravels.ui.components.DateField
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.edit.ExpenseEditor
import com.cortins.carlostravels.ui.edit.OriginalState
import com.cortins.carlostravels.ui.edit.PhotoEditor
import com.cortins.carlostravels.ui.edit.Prefill
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Forms pushed to their edges: odd data, tiny screens, huge letters, fast fingers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EdgeCaseFormTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val photo = Photo("alfama", "ana", 1_800_000_000_000, "2026-10-09", caption = "Alfama", width = 800, height = 600)
    private var closed = false
    private var saved: Photo? = null

    private fun has(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        CarlosTravelsTheme {
            CompositionLocalProvider(LocalMedia provides SampleMedia(ApplicationProvider.getApplicationContext())) {
                content()
            }
        }
    }

    private fun photoEditor(initial: Photo = photo) = show {
        PhotoEditor(
            initial, "Ana", OriginalState.NONE, near = null, onViewOriginal = {}, onSaveOriginal = {},
            onSave = { saved = it }, onDelete = {}, onClose = { closed = true },
        )
    }

    private fun back() {
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun `leaving a photo with a changed caption asks first, like every other form`() {
        photoEditor()
        compose.onNode(hasSetTextAction() and hasText("Alfama")).performScrollTo().performTextInput(" al atardecer")
        back()
        assertTrue(has("¿Descartar los cambios?"))
        assertFalse(closed)
        compose.onNodeWithText("Cancelar").performClick()
        assertTrue(has("al atardecer"))
        compose.onNodeWithContentDescription("Cerrar").performClick()
        compose.onNodeWithText("Descartar").performClick()
        assertTrue(closed)
        assertNull(saved)
    }

    @Test
    fun `leaving a photo untouched closes at once`() {
        photoEditor()
        back()
        assertTrue(closed)
    }

    @Test
    fun `a day outside the calendar of the picker opens it instead of closing the app`() {
        // A camera with a wrong clock, or another phone, can say any year.
        var day by mutableStateOf("2026-10-09")
        var chosen: String? = null
        show { DateField("Día", day, { chosen = it }) }
        for (odd in listOf("2150-01-01", "1899-12-31", "9999-12-31", "no es un día", "")) {
            day = odd
            compose.onNodeWithText("Día").performClick()
            compose.waitForIdle()
            assertTrue(odd, has("Cancelar"))
            compose.onNodeWithText("Cancelar").performClick()
            assertNull(chosen)
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h480dp-xhdpi", fontScale = 2f)
    fun `with the largest letters on a small screen an expense can still be written and saved`() {
        var expense: Expense? = null
        val blank = Expense(
            "ana", "ana", "", 0, "EUR", "1", Category.OTHER, "2026-10-09", listOf("ana", "marta", "luis", "pablo"),
        )
        show {
            ExpenseEditor(
                SampleData.state, blank, "Nuevo gasto", Prefill.NONE, hint = null, lookingForHint = false,
                alreadyConfirmed = false, onSave = { expense = it }, onDelete = null, onDiscardReceipt = null,
                onClose = {},
            )
        }
        compose.onNode(hasSetTextAction() and hasText("Concepto")).performScrollTo().performTextInput("Cena")
        compose.onNode(hasSetTextAction() and hasText("Importe")).performScrollTo().performTextInput("12,5")
        compose.onNodeWithText("Guardar").performScrollTo().assertIsDisplayed().assertHasClickAction().performClick()
        assertEquals(1250L, expense?.amountMinor)
    }
}
