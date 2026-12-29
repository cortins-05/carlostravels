package com.cortins.carlostravels.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.receipts.ModelDownload
import com.cortins.carlostravels.receipts.ModelStatus
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.expenses.ExpensesActions
import com.cortins.carlostravels.ui.expenses.ExpensesScreen
import com.cortins.carlostravels.ui.expenses.ReaderUi
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val MB = 1024L * 1024

class ModelDownloadProgressTest {
    private fun follow(resumed: Boolean, vararg news: ModelDownload) =
        news.fold(null as ModelDownload?) { before, next -> next.after(before, resumed) }!!

    @Test
    fun `a known total is kept and never passed`() {
        val half = follow(false, ModelDownload(0, 100), ModelDownload(50, 100))
        assertEquals(ModelDownload(50, 100), half)
        assertEquals(0.5f, half.fraction)
        // Never backwards.
        assertEquals(50L, follow(false, ModelDownload(50, 100), ModelDownload(20, 100)).done)
    }

    @Test
    fun `an unknown, resumed or too small total is not shown`() {
        assertNull(follow(false, ModelDownload(10)).fraction)
        assertNull(follow(false, ModelDownload(0, 0), ModelDownload(10, 0)).total)
        assertNull(follow(true, ModelDownload(0, 100), ModelDownload(10, 100)).total)
        val passed = follow(false, ModelDownload(0, 100), ModelDownload(150, 100), ModelDownload(160, 100))
        assertNull(passed.total)
        assertEquals(160L, passed.done)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModelCardTest {
    @get:Rule
    val compose = createComposeRule()

    private val state = SampleData.state.copy(expenses = emptyList(), receipts = emptyList(), readings = emptyList())
    private var reader by mutableStateOf(ReaderUi(ModelStatus.DOWNLOADABLE))
    private var dark by mutableStateOf(false)
    private var asked = 0

    private fun show() {
        val media = SampleMedia(ApplicationProvider.getApplicationContext<Context>())
        compose.setContent {
            CarlosTravelsTheme(dark) {
                CompositionLocalProvider(LocalMedia provides media) {
                    androidx.compose.material3.Surface { ExpensesScreen(state, reader, ExpensesActions(downloadModel = { asked++ })) }
                }
            }
        }
    }

    private fun bar(info: ProgressBarRangeInfo) =
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, info))

    @Test
    fun `from the offer to the end, through a failure`() {
        show()
        compose.onNodeWithText("Descargar lector de tickets").performClick()
        assertEquals(1, asked)

        reader = ReaderUi(ModelStatus.DOWNLOADING, download = ModelDownload(320 * MB, 1200 * MB))
        compose.onNodeWithText("Llevamos 320 MB de 1.200 MB · faltan 880 MB (27\u00a0%)").assertExists()
        bar(ProgressBarRangeInfo(320f / 1200f, 0f..1f)).assertExists()
        val folder = System.getProperty("shotsDir")
        compose.onRoot().captureRoboImage("$folder/descarga-claro.png")
        dark = true
        compose.onRoot().captureRoboImage("$folder/descarga-oscuro.png")

        reader = ReaderUi(ModelStatus.DOWNLOADING, download = ModelDownload(320 * MB))
        compose.onNodeWithText("Llevamos 320 MB").assertExists()
        compose.onNodeWithText("%", substring = true).assertDoesNotExist()
        bar(ProgressBarRangeInfo.Indeterminate).assertExists()

        reader = ReaderUi(ModelStatus.DOWNLOADABLE, downloadFailed = true)
        compose.onNodeWithText("Comprueba la conexión", substring = true).assertExists()
        compose.onNodeWithText("Reintentar").performClick()
        assertEquals(2, asked)

        reader = ReaderUi(ModelStatus.AVAILABLE)
        compose.onNodeWithText("Descargar lector de tickets").assertDoesNotExist()
        compose.onNodeWithText("Reintentar").assertDoesNotExist()
    }
}
