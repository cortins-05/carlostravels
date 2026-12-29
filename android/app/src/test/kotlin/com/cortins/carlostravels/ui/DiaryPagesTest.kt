package com.cortins.carlostravels.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.diary.DiaryActions
import com.cortins.carlostravels.ui.diary.DiaryScreen
import com.cortins.carlostravels.ui.motion.LocalReducedMotion
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The days of the diary as pages that turn under the finger. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiaryPagesTest {
    @get:Rule
    val compose = createComposeRule()

    private val sample = SampleData.state
    private val days = sample.days
    private var day by mutableStateOf("")
    private val media = SampleMedia(ApplicationProvider.getApplicationContext())

    /** Enough notes on the first day to scroll it. */
    private val long = sample.copy(
        notes = sample.notes + (1..30).map {
            val written = sample.notes.first()
            written.copy(id = "larga$it", value = written.value.copy(text = "Apunte $it", createdAt = Long.MAX_VALUE / 2 + it, day = days.first()))
        },
    )

    private fun show(state: TripState = sample, start: String = days.first(), reduced: Boolean = false) {
        day = start
        compose.setContent {
            CarlosTravelsTheme {
                CompositionLocalProvider(LocalReducedMotion provides reduced, LocalMedia provides media) {
                    DiaryScreen(state, day, DiaryActions(selectDay = { day = it }))
                }
            }
        }
    }

    private val pages = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
    private val list = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    private fun heading(number: Int) = compose.onNodeWithText("página $number de ${days.size}")
    private fun tab(index: Int) = compose.onNode(isSelectable() and hasText(shortDay(index)))
    private fun shortDay(index: Int) = com.cortins.carlostravels.domain.Dates.short(days[index])

    private fun swipe(forward: Boolean = true) {
        compose.onNode(pages).performTouchInput { if (forward) swipeLeft() else swipeRight() }
        compose.waitForIdle()
    }

    @Test
    fun `swiping turns the day, and the tabs follow`() {
        show()
        swipe()
        assertEquals(days[1], day)
        heading(2).assertIsDisplayed()
        tab(1).assertIsSelected()
        swipe()
        assertEquals(days[2], day)
        swipe(forward = false)
        assertEquals(days[1], day)
    }

    @Test
    fun `a tab brings its page, and swiping goes on from there`() {
        show()
        tab(2).performClick()
        compose.waitForIdle()
        heading(3).assertIsDisplayed()
        swipe(forward = false)
        assertEquals(days[1], day)
        // Back to the day the pages were last left on by a swipe.
        tab(0).performClick()
        compose.waitForIdle()
        tab(1).performClick()
        compose.waitForIdle()
        heading(2).assertIsDisplayed()
        assertEquals(days[1], day)
    }

    @Test
    fun `without animations the other day is there at once`() {
        show(reduced = true)
        compose.waitForIdle()
        val start = compose.mainClock.currentTime
        compose.runOnUiThread { day = days[2] }
        compose.waitForIdle()
        heading(3).assertIsDisplayed()
        assertTrue("took ${compose.mainClock.currentTime - start} ms", compose.mainClock.currentTime - start < Motion.PAGE)
    }

    @Test
    fun `each day keeps its own place, also when the screen is made again`() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            var chosen by rememberSaveable { mutableStateOf(days.first()) }
            day = chosen
            CarlosTravelsTheme {
                CompositionLocalProvider(LocalMedia provides media) {
                    DiaryScreen(long, chosen, DiaryActions(selectDay = { chosen = it }))
                }
            }
        }
        compose.onNode(list).performScrollToNode(hasText("Apunte 25"))
        // Scrolling up and down does not turn the page.
        compose.onNode(list).performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertEquals(days[0], day)
        swipe()
        heading(2).assertIsDisplayed()
        swipe(forward = false)
        compose.onNodeWithText("Apunte 30").assertExists()
        heading(1).assertDoesNotExist()
        swipe()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertEquals(days[1], day)
        heading(2).assertIsDisplayed()
        swipe(forward = false)
        heading(1).assertDoesNotExist()
    }

    @Test
    fun `a screen reader can change day from the heading`() {
        show(start = days[1])
        val actions = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Día anterior", "Día siguiente"), actions.map { it.label })
        compose.runOnUiThread { actions[1].action() }
        compose.waitForIdle()
        assertEquals(days[2], day)
        heading(3).assertIsDisplayed()
    }

    @Test
    fun `a trip of one day has nowhere to turn`() {
        val trip = sample.trip.copy(value = sample.trip.value.copy(startDate = days[0], endDate = days[0]))
        val single = TripState(trip, sample.members, myMemberId = sample.myMemberId)
        show(single)
        compose.onNode(list).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(days[0], day)
        compose.onNodeWithText("página 1 de 1").assertIsDisplayed()
    }
}
