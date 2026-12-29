package com.cortins.carlostravels.ui

import android.content.Context
import android.graphics.drawable.ColorDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.Profile
import com.cortins.carlostravels.data.connection.ConnectionState
import com.cortins.carlostravels.data.connection.GroupStatus
import com.cortins.carlostravels.ui.groups.GroupsScreen
import com.cortins.carlostravels.ui.groups.GroupsActions
import com.cortins.carlostravels.MainActivity
import com.cortins.carlostravels.data.Settings
import com.cortins.carlostravels.data.ThemeMode
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Group
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.ReceiptItem
import com.cortins.carlostravels.domain.Record
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.ui.components.ConfirmDialog
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.diary.DiaryActions
import com.cortins.carlostravels.ui.diary.DiaryScreen
import com.cortins.carlostravels.ui.edit.ExpenseEditor
import com.cortins.carlostravels.ui.edit.NoteEditor
import com.cortins.carlostravels.ui.edit.Prefill
import com.cortins.carlostravels.ui.expenses.ExpensesActions
import com.cortins.carlostravels.ui.expenses.ExpensesScreen
import com.cortins.carlostravels.ui.expenses.ReaderUi
import com.cortins.carlostravels.ui.map.LocalMapRenderer
import com.cortins.carlostravels.ui.map.MapRenderer
import com.cortins.carlostravels.ui.map.MapScreen
import com.cortins.carlostravels.ui.memory.MemoryScreen
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.cortins.carlostravels.ui.theme.DarkColors
import com.cortins.carlostravels.ui.theme.LightColors
import com.cortins.carlostravels.ui.theme.LocalDarkTheme
import com.cortins.carlostravels.ui.theme.Palette
import com.cortins.carlostravels.ui.trip.Tab
import com.cortins.carlostravels.ui.trip.TripScaffold
import com.cortins.carlostravels.ui.trips.TripListScreen
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The colour pairs the screens really use, against WCAG: 4.5 for text, 3 for icons and borders. */
class ContrastTest {
    private fun ratio(a: Color, b: Color): Float {
        val (low, high) = listOf(a.luminance(), b.luminance()).sorted()
        return (high + 0.05f) / (low + 0.05f)
    }

    private fun check(theme: String, minimum: Float, pairs: List<Pair<String, Pair<Color, Color>>>) {
        val failed = pairs.filter { ratio(it.second.first, it.second.second) < minimum }
            .map { "$theme ${it.first}: ${ratio(it.second.first, it.second.second)}" }
        assertEquals(emptyList<String>(), failed)
    }

    @Test
    fun `text can be read in both themes`() {
        for (c in listOf(LightColors, DarkColors)) {
            val pairs = mutableListOf<Pair<String, Pair<Color, Color>>>()
            val surfaces = listOf("paper" to c.paper, "card" to c.card, "cardRaised" to c.cardRaised)
            for ((name, surface) in surfaces) {
                pairs += "ink on $name" to (c.ink to surface)
                pairs += "muted on $name" to (c.muted to surface)
                pairs += "tealAccent on $name" to (c.tealAccent to surface)
                pairs += "berryAccent on $name" to (c.berryAccent to surface)
            }
            pairs += "ink on sky" to (c.ink to c.sky)
            pairs += "muted on sky" to (c.muted to c.sky)
            pairs += "ink on tabIdle" to (c.ink to c.tabIdle)
            pairs += "onSun on sun" to (c.onSun to c.sun)
            pairs += "onSunMuted on sun" to (c.onSunMuted to c.sun)
            pairs += "sunOnTeal on teal" to (c.sunOnTeal to c.teal)
            pairs += "onFill on teal" to (c.onFill to c.teal)
            pairs += "onFill on berry" to (c.onFill to c.berry)
            pairs += "onPhotoFrame on photoFrame" to (c.onPhotoFrame to c.photoFrame)
            pairs += "onViewer on viewer" to (c.onViewer to c.viewer)
            // The selected day of the date picker.
            pairs += "picked day" to ((if (c.dark) c.paper else c.onFill) to c.tealAccent)
            Palette.members.forEach { pairs += "initial on $it" to (c.onFill to Palette.parse(it)) }
            check(if (c.dark) "dark" else "light", 4.5f, pairs)
        }
    }

    @Test
    fun `borders and marks can be told apart`() {
        for (c in listOf(LightColors, DarkColors)) {
            val pairs = mutableListOf(
                "tealAccent on paper" to (c.tealAccent to c.paper),
                "berryAccent on tabIdle" to (c.berryAccent to c.tabIdle),
                "controlBorder on paper" to (c.controlBorder to c.paper),
                "controlBorder on card" to (c.controlBorder to c.card),
                "controlBorder on cardRaised" to (c.controlBorder to c.cardRaised),
            )
            if (c.dark) {
                pairs += "selectedRing on paper" to (c.selectedRing to c.paper)
                pairs += "selectedRing on card" to (c.selectedRing to c.card)
                pairs += "memberRing on card" to (c.memberRing to c.card)
                pairs += "memberRing on cardRaised" to (c.memberRing to c.cardRaised)
            }
            check(if (c.dark) "dark" else "light", 3f, pairs)
        }
    }
}

/** Every screen by day and by night, to be looked at side by side. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DarkScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val state = SampleData.state
    private var dark by mutableStateOf(false)
    private val expense = Expense(
        "ana", "ana", "Casa Piriquita", 4520, "EUR", "1", Category.FOOD, "2026-10-11",
        listOf("ana", "marta", "luis", "pablo"),
        items = listOf(
            ReceiptItem("1", "Bacalhau à Brás", "2", 2700, Category.FOOD),
            ReceiptItem("2", "Vinho verde", amountMinor = 950),
            ReceiptItem("3", "??", amountMinor = 0),
        ),
    )

    private fun show(fontScale: Float = 1f, tab: Tab? = null, content: @Composable () -> Unit) {
        val media = SampleMedia(ApplicationProvider.getApplicationContext<Context>())
        compose.setContent {
            val density = LocalDensity.current
            CarlosTravelsTheme(dark) {
                CompositionLocalProvider(
                    LocalMedia provides media,
                    LocalDensity provides Density(density.density, fontScale),
                ) {
                    if (tab != null) TripScaffold(tab, {}, content) else content()
                }
            }
        }
    }

    /** The same composition, first by day and then by night: nothing is lost in between. */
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
    fun diary() {
        show(tab = Tab.DIARY) { DiaryScreen(state, "2026-10-10", DiaryActions()) }
        both("tema-diario")
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h1900dp-xhdpi")
    fun `expenses and breakdown`() {
        show(tab = Tab.EXPENSES) { ExpensesScreen(state, ReaderUi(), ExpensesActions()) }
        both("tema-gastos")
    }

    @Test
    fun recap() {
        show(tab = Tab.MEMORY) { MemoryScreen(state, null, {}, {}) }
        both("tema-recuerdo")
    }

    @Test
    fun `whole map screen`() {
        val placeholder = MapRenderer { content, modifier ->
            Box(modifier.background(if (content.dark) Color(0xFF11241F) else Color(0xFFDCEBDD)), Alignment.Center) {
                Text("[ mapa no disponible en las pruebas: ${content.stops.size} paradas ]")
            }
        }
        show(tab = Tab.MAP) {
            CompositionLocalProvider(LocalMapRenderer provides placeholder) {
                MapScreen(state, dark = LocalDarkTheme.current)
            }
        }
        both("tema-mapa")
    }

    @Test
    fun `trip list`() {
        show {
            TripListScreen(listOf(Record("t", "t", Trip("Lisboa", "2026-10-09", "2026-10-12", "EUR"))), {}, {}, {})
        }
        both("tema-viajes")
    }

    private fun family(mode: ThemeMode = ThemeMode.AUTO): @Composable () -> Unit = {
        GroupsScreen(
            listOf(GroupStatus(Group("f", "Casa"), ConnectionState())), null, GroupsActions(),
            profile = Profile("Ana", "#0B5D53"), themeMode = mode, version = "0.3.0",
        )
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h1300dp-xhdpi")
    fun `my family`() {
        show(content = family())
        both("tema-familia")
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h2600dp-xhdpi")
    fun `my family with letters twice the size`() {
        show(fontScale = 2f, content = family(ThemeMode.DARK))
        both("tema-familia-letra-2")
        compose.onNodeWithText("Versión 0.3.0").performScrollTo()
    }

    @Test
    fun `note form`() {
        show { NoteEditor(Note("ana", "Llegamos con sol", 0, "2026-10-10"), false, {}, null, {}) }
        both("tema-nota")
    }

    @Test
    @Config(qualifiers = "es-rES-w390dp-h1900dp-xhdpi")
    fun `expense form with its lines`() {
        show {
            ExpenseEditor(
                state, expense, "Confirmar ticket", Prefill.AI_PROPOSAL, hint = null, lookingForHint = false,
                alreadyConfirmed = false, onSave = {}, onDelete = {}, onDiscardReceipt = null, onClose = {},
            )
        }
        compose.onNodeWithText("Ver desglose", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Vinho verde", substring = true).performScrollTo().performClick()
        both("tema-gasto")
    }

    @Test
    fun `confirm dialog`() {
        show { ConfirmDialog("¿Borrar?", "Se borrará de todos los móviles.", "Borrar", {}, {}) }
        both("tema-dialogo", screen = true)
    }

    @Test
    fun `choosing the day`() {
        show { NoteEditor(Note("ana", "", 0, "2026-10-10"), false, {}, null, {}, state.days) }
        compose.onNodeWithText("Cambiar día").performClick()
        both("tema-cambiar-dia", screen = true)
    }

    @Test
    fun `date picker`() {
        show { NoteEditor(Note("ana", "", 0, "2026-10-10"), false, {}, null, {}) }
        compose.onNodeWithText("2026", substring = true).performClick()
        both("tema-fecha", screen = true)
    }

    @Test
    fun `changing the theme keeps what is being written`() {
        show { NoteEditor(Note("ana", "", 0, "2026-10-10"), false, {}, null, {}) }
        compose.onNode(hasSetTextAction()).performTextInput("A medio escribir")
        dark = true
        compose.onNodeWithText("A medio escribir").assertExists()
    }
}

/** The stored choice, from "Mi familia" to the first frame of the next launch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeChoiceTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `automatic until chosen, and remembered`() {
        val settings = Settings(context)
        assertEquals(ThemeMode.AUTO, settings.themeMode.value)
        compose.setContent {
            CarlosTravelsTheme {
                GroupsScreen(
                    emptyList(), null, GroupsActions(),
                    themeMode = ThemeMode.AUTO, onThemeMode = settings::setThemeMode,
                )
            }
        }
        compose.onNodeWithText("Oscuro").performScrollTo().performClick()
        assertEquals(ThemeMode.DARK, settings.themeMode.value)
        assertEquals(ThemeMode.DARK, Settings(context).themeMode.value)
    }

    private fun windowColour(): Int {
        var colour = 0
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { colour = (it.window.decorView.background as ColorDrawable).color }
        }
        return colour
    }

    @Test
    fun `a dark choice opens on a dark window even on a light phone`() {
        Settings(context).setThemeMode(ThemeMode.DARK)
        assertEquals(DarkColors.paper.toArgb(), windowColour())
    }

    @Test
    @Config(qualifiers = "+night")
    fun `a light choice opens on a light window even on a dark phone`() {
        Settings(context).setThemeMode(ThemeMode.LIGHT)
        assertEquals(LightColors.paper.toArgb(), windowColour())
    }
}
