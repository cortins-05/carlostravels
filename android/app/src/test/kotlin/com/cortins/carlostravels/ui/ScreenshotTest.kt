package com.cortins.carlostravels.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.ReceiptProposal
import com.cortins.carlostravels.ui.edit.ExpenseEditor
import com.cortins.carlostravels.ui.edit.Prefill
import com.cortins.carlostravels.ui.edit.expenseFrom
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.diary.DiaryActions
import com.cortins.carlostravels.ui.diary.DiaryScreen
import com.cortins.carlostravels.ui.expenses.ExpensesActions
import com.cortins.carlostravels.ui.expenses.ExpensesScreen
import com.cortins.carlostravels.ui.expenses.ReaderUi
import com.cortins.carlostravels.ui.map.LocalMapRenderer
import com.cortins.carlostravels.ui.map.MapRenderer
import com.cortins.carlostravels.ui.map.MapScreen
import com.cortins.carlostravels.ui.memory.MemoryScreen
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.cortins.carlostravels.ui.trip.Tab
import com.cortins.carlostravels.ui.trip.TripScaffold
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    /** The native map cannot run here; this box only marks where it goes. */
    private val placeholderMap = MapRenderer { content, modifier ->
        Box(modifier.background(Color(0xFFDDE6D9)), contentAlignment = Alignment.Center) {
            Text("[ mapa no disponible en las pruebas: ${content.stops.size} paradas ]")
        }
    }

    private fun shoot(name: String, tab: Tab?, fontScale: Float = 1f, content: @Composable () -> Unit) {
        val media = SampleMedia(ApplicationProvider.getApplicationContext<Context>())
        compose.setContent {
            val density = LocalDensity.current
            CarlosTravelsTheme {
                CompositionLocalProvider(
                    LocalMedia provides media,
                    LocalMapRenderer provides placeholderMap,
                    LocalDensity provides Density(density.density, fontScale),
                ) {
                    if (tab != null) TripScaffold(tab, {}, content) else content()
                }
            }
        }
        val folder = System.getProperty("shotsDir")
        compose.onRoot().captureRoboImage("$folder/$name.png")
    }

    private val state = SampleData.state

    @Test
    fun diary() = shoot("diario", Tab.DIARY) { DiaryScreen(state, "2026-10-10", DiaryActions()) }

    @Test
    fun map() = shoot("mapa", Tab.MAP) { MapScreen(state) }

    @Test
    fun expenses() = shoot("gastos", Tab.EXPENSES) { ExpensesScreen(state, ReaderUi(), ExpensesActions()) }

    @Test
    fun memory() = shoot("recuerdo", Tab.MEMORY) { MemoryScreen(state, null, {}, {}) }

    @Test
    fun diaryLargeText() = shoot("diario-letra-1_5", Tab.DIARY, 1.5f) { DiaryScreen(state, "2026-10-10", DiaryActions()) }

    @Test
    fun expensesLargeText() =
        shoot("gastos-letra-1_5", Tab.EXPENSES, 1.5f) { ExpensesScreen(state, ReaderUi(), ExpensesActions()) }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h1500dp-xhdpi")
    fun pendingTickets() =
        shoot("gastos-pendientes", Tab.EXPENSES) { ExpensesScreen(state, ReaderUi(), ExpensesActions()) }

    @Test
    fun receiptConfirmation() = shoot("ticket-confirmar", null) {
        val proposal = ReceiptProposal("Casa Piriquita", "2026-10-11", 2350, "EUR")
        val blank = Expense("ana", "ana", "", 0, "EUR", "1", Category.OTHER, "2026-10-11", listOf("ana", "marta"))
        ExpenseEditor(
            state, expenseFrom(blank, proposal, "EUR"), "Confirmar ticket", Prefill.AI_PROPOSAL,
            hint = null, lookingForHint = false, alreadyConfirmed = false,
            onSave = {}, onDelete = null, onDiscardReceipt = {}, onClose = {},
        )
    }
}
