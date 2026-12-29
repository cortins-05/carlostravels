package com.cortins.carlostravels.regression

import android.content.Context
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.ui.motion.CountingAmount
import com.cortins.carlostravels.ui.motion.Entrance
import com.cortins.carlostravels.ui.motion.FreshItems
import com.cortins.carlostravels.ui.motion.LocalFresh
import com.cortins.carlostravels.ui.motion.LocalReducedMotion
import com.cortins.carlostravels.ui.motion.entrance
import com.cortins.carlostravels.ui.motion.isMotionReduced
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.motion.rememberProgress
import com.cortins.carlostravels.ui.motion.touchCompletes
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.cortins.carlostravels.ui.theme.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MotionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val fresh = FreshItems()
    private var taps = 0

    @Composable
    private fun Card(kind: Entrance, reduced: Boolean = false) {
        CompositionLocalProvider(LocalFresh provides fresh, LocalReducedMotion provides reduced) {
            Box(Modifier.size(200.dp).background(Color.White).testTag("stage")) {
                Box(Modifier.entrance("x", kind).size(120.dp).background(Color.Red).clickable { taps++ }.testTag("card"))
            }
        }
    }

    private fun picture() = compose.onNodeWithTag("stage").captureToImage().asAndroidBitmap()

    private fun frames(millis: Long) {
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(millis)
    }

    @Test
    fun `an entrance moves and ends exactly on the static design`() {
        for (kind in Entrance.entries) assertTrue(kind.millis in 200..450)
        fresh.add("x")
        compose.mainClock.autoAdvance = false
        compose.setContent { Card(Entrance.PHOTO) }
        frames(100)
        val moving = picture()
        compose.mainClock.advanceTimeBy(Entrance.PHOTO.millis.toLong())
        val finished = picture()
        assertFalse(moving.sameAs(finished))
        // Already consumed: a second composition is the static design.
        assertFalse(fresh.take("x"))
    }

    @Test
    fun `tapping while it moves works`() {
        fresh.add("x")
        compose.mainClock.autoAdvance = false
        compose.setContent { Card(Entrance.TICKET) }
        frames(250)
        compose.onNodeWithTag("card").performTouchInput { click() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(1, taps)
    }

    @Test
    fun `with motion removed it is finished from the first frame`() {
        fresh.add("x")
        compose.mainClock.autoAdvance = false
        compose.setContent { Card(Entrance.STAMP, reduced = true) }
        frames(0)
        val first = picture()
        compose.mainClock.advanceTimeBy(1_000)
        assertTrue(first.sameAs(picture()))
        assertFalse(fresh.take("x"))
    }

    @Test
    fun `recreating the screen does not play it again`() {
        fresh.add("x")
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Card(Entrance.NOTE) }
        compose.waitForIdle()
        val finished = picture()
        compose.mainClock.autoAdvance = false
        restoration.emulateSavedInstanceStateRestore()
        frames(0)
        assertTrue(finished.sameAs(picture()))
    }

    @Test
    fun `the counter only ever announces the exact amount and ends on it`() {
        var amount by mutableLongStateOf(1_000)
        compose.setContent {
            CarlosTravelsTheme {
                CompositionLocalProvider(LocalFresh provides fresh) {
                    Box(Modifier.size(200.dp, 60.dp).background(Color.White).testTag("stage")) {
                        CountingAmount("total", amount, { "$it cents" }, Type.heading(30))
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            amount = 987_654
            Snapshot.sendApplyNotifications()
        }
        frames(100)
        compose.onNodeWithText("987654 cents").assertExists()
        val counting = picture()
        compose.mainClock.advanceTimeBy(600)
        val ended = picture()
        assertFalse(counting.sameAs(ended))
        // Drawn exactly like the figure itself.
        compose.runOnUiThread { fresh.shown("total", 987_654) }
        compose.mainClock.advanceTimeBy(600)
        assertTrue(ended.sameAs(picture()))
    }

    @Test
    fun `a touch finishes a long entrance and still reaches its target`() {
        lateinit var time: Animatable<Float, AnimationVector1D>
        compose.mainClock.autoAdvance = false
        compose.setContent {
            time = rememberProgress(true, Motion.COLLAGE, linear = true)
            Box(Modifier.size(200.dp).touchCompletes(time)) {
                Box(Modifier.size(100.dp).clickable { taps++ }.testTag("card"))
            }
        }
        frames(100)
        assertTrue(time.value < 1f)
        compose.onNodeWithTag("card").performTouchInput { click() }
        frames(16)
        assertEquals(1f, time.value)
        assertEquals(1, taps)
    }

    @Test
    fun `the system animator scale at zero means no motion`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(isMotionReduced(context))
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        assertTrue(isMotionReduced(context))
    }
}
