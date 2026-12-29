package com.cortins.carlostravels.regression

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Member
import com.cortins.carlostravels.domain.Money
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Place
import com.cortins.carlostravels.domain.Record
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.export.MemoryPdf
import com.cortins.carlostravels.ui.SampleMedia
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
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The four tabs with the worst data a trip can hold, on the worst screens: nothing may close the
 * app, hide the main action or change a figure.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HostileScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val map = MapRenderer { content, modifier ->
        Box(modifier.background(Color(0xFFDDE6D9))) { Text("${content.stops.size} paradas") }
    }

    private val day = "2026-10-09"
    private val longName = "Maximiliano Alejandro de Todos"
    private val members = (1..12).map { Record("m$it", "t", Member(if (it == 2) longName else "Viajera $it 🧳", "#0B5D53")) }

    private fun expense(id: String, title: String, minor: Long, currency: String, rate: String, payer: String, among: List<String>) =
        Record(id, "t", Expense(payer, payer, title, minor, currency, rate, Category.FOOD, day, among))

    /** As it could arrive from another phone or survive from an older version. */
    private val state = TripState(
        // Ends before it starts.
        trip = Record("t", "t", Trip("Vuelta al mundo en ochenta días 🌍🎒 con toda la familia Pérez", "2026-10-12", "2026-10-09", "EUR")),
        members = members,
        photos = listOf(
            Record("p1", "t", Photo("alfama", "m1", 1, day, 91.0, 500.0, "x".repeat(120), 0, 0)),
            Record("p2", "t", Photo("gone", "nobody", Long.MAX_VALUE, "2150-01-01", width = 1, height = 30000)),
            Record("p3", "t", Photo("belem", "m3", 2, day, 0.0, 180.0, width = 8000, height = 10)),
        ),
        notes = listOf(Record("n1", "t", Note("nobody", "Línea sin fin ".repeat(140), 3, day))),
        places = listOf(Record("pl", "t", Place("m2", "Llanfairpwllgwyngyllgogerychwyrndrobwllllantysiliogogogoch", -17.0, 179.999, 4, day, "c".repeat(500)))),
        expenses = listOf(
            expense("e1", "Cena", 1000, "EUR", "1", "m1", members.map { it.id }),
            // Paid by someone who is no longer in the trip.
            expense("e2", "De alguien que ya no está", 2000, "EUR", "1", "ghost", listOf("m1", "ghost")),
            expense("e3", "Sin nadie", 5000, "EUR", "1", "m1", emptyList()),
            expense("e4", "Cambio imposible", 5000, "USD", "1e999", "m1", listOf("m1")),
            expense("e5", "Moneda desconocida", 5000, "ZZZ", "0", "m1", listOf("m1")),
            expense("e6", "El mayor importe que cabe", 999_999_999_999_999, "EUR", "1", "m2", listOf("m1", "m2")),
            expense("e7", "Negativo", -300, "EUR", "1", "m2", listOf("m1", "m2")),
            expense("e8", "Pagado por el del nombre largo", 123456, "EUR", "1", "m2", listOf("m1", "m2")),
        ),
        myMemberId = "m1",
    )

    private fun show(tab: Tab, name: String, content: @Composable () -> Unit) {
        compose.setContent {
            CarlosTravelsTheme {
                CompositionLocalProvider(
                    LocalMedia provides SampleMedia(ApplicationProvider.getApplicationContext<Context>()),
                    LocalMapRenderer provides map,
                ) {
                    TripScaffold(tab, {}, content)
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("${System.getProperty("shotsDir")}/limite-$name.png")
    }

    private fun diary(name: String) {
        show(Tab.DIARY, "diario-$name") { DiaryScreen(state, day, DiaryActions()) }
        compose.onNodeWithText("Añadir al diario").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("Gastos").assertIsDisplayed()
    }

    private fun expenses(name: String) {
        show(Tab.EXPENSES, "gastos-$name") { ExpensesScreen(state, ReaderUi(), ExpensesActions()) }
        compose.onNodeWithText("Fotografiar un ticket").assertIsDisplayed().assertHasClickAction()
        // Only the expenses that can be counted are counted, to the cent.
        val total = Money.format(1000 + 2000 + 999_999_999_999_999 - 300 + 123456, "EUR")
        assertTrue(compose.onAllNodesWithText(total).fetchSemanticsNodes().isNotEmpty())
    }

    private fun widthDp(text: String): Float {
        val node = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().first()
        return node.size.width / node.layoutInfo.density.density
    }

    @Test
    fun `a long name or a huge amount beside it leaves room to read what the expense was`() {
        show(Tab.EXPENSES, "gastos-nombres") { ExpensesScreen(state, ReaderUi(), ExpensesActions()) }
        // It used to be squeezed into a column one letter wide.
        assertTrue(widthDp("El mayor importe que cabe") > 100f)
        assertTrue(widthDp("Pagado por el del nombre largo") > 100f)
    }

    @Test
    fun `the accounts leave out what cannot be counted and still add up`() {
        val totals = state.totals
        assertEquals(1000L + 2000 + 999_999_999_999_999 - 300 + 123456, totals.totalMinor)
        assertEquals(0L, totals.balances.values.sum())
        assertEquals(0L, totals.balances.values.sum() + totals.transfers.sumOf { 0L })
        // Settling leaves everyone at zero, the absent member included.
        val after = totals.balances.toMutableMap()
        totals.transfers.forEach {
            after[it.fromId] = after.getValue(it.fromId) + it.amountMinor
            after[it.toId] = after.getValue(it.toId) - it.amountMinor
        }
        assertTrue(after.values.all { it == 0L })
        assertTrue(state.days.containsAll(listOf(day, "2150-01-01")))
    }

    @Test
    fun `the keepsake is written with the same trip, whatever it holds`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val media = SampleMedia(context)
        val out = ByteArrayOutputStream()
        // One photo has lost its file.
        MemoryPdf(context, { if (it == "gone") File(context.cacheDir, "missing") else media.full(it) }).write(state, out)
        val pdf = out.toByteArray()
        assertEquals("%PDF-", String(pdf, 0, 5, Charsets.ISO_8859_1))
        assertTrue(String(pdf, pdf.size - 8, 8, Charsets.ISO_8859_1).contains("%%EOF"))
        // And with nothing at all.
        val empty = ByteArrayOutputStream()
        MemoryPdf(context, media::full).write(TripState(trip = state.trip), empty)
        assertTrue(empty.size() > 200)
    }

    @Test
    fun `diary on an ordinary screen`() = diary("normal")

    @Test
    fun `expenses on an ordinary screen`() = expenses("normal")

    @Test
    fun `map without impossible positions`() {
        show(Tab.MAP, "mapa") { MapScreen(state) }
        // Positions outside the planet never reach the map: one photo and the place are left.
        assertTrue(compose.onAllNodesWithText("2 paradas").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun `memory`() = show(Tab.MEMORY, "recuerdo") { MemoryScreen(state, null, {}, {}) }

    @Test
    @Config(sdk = [36], qualifiers = "es-rES-w360dp-h640dp-xhdpi", fontScale = 2f)
    fun `diary on a small screen with the largest letters`() = diary("pequeno-letra-2")

    @Test
    @Config(sdk = [36], qualifiers = "es-rES-w360dp-h640dp-xhdpi", fontScale = 2f)
    fun `expenses on a small screen with the largest letters`() = expenses("pequeno-letra-2")

    // Half a Pixel in split screen.
    @Test
    @Config(sdk = [36], qualifiers = "es-rES-w411dp-h400dp-xhdpi")
    fun `diary in half a screen`() = diary("media-pantalla")

    @Test
    @Config(sdk = [36], qualifiers = "es-rES-w411dp-h400dp-xhdpi")
    fun `expenses in half a screen`() = expenses("media-pantalla")

    private fun left(text: String) =
        compose.onAllNodesWithText(text).fetchSemanticsNodes().first().boundsInRoot.left

    @Test
    @Config(sdk = [36], qualifiers = "ar-rEG-w390dp-h844dp-xhdpi")
    fun `diary on a phone set to Arabic`() {
        diary("arabe")
        // Written in Spanish, so laid out as Spanish: not mirrored.
        assertTrue(left("Diario") < left("Recuerdo"))
        assertTrue(left("Vie 9") < left("Jue 1"))
    }

    @Test
    @Config(sdk = [36], qualifiers = "ar-rEG-w390dp-h844dp-xhdpi")
    fun `expenses on a phone set to Arabic`() = expenses("arabe")
}
