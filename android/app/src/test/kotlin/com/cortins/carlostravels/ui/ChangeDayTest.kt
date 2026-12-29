package com.cortins.carlostravels.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.ui.components.LocalMedia
import com.cortins.carlostravels.ui.edit.OriginalState
import com.cortins.carlostravels.ui.edit.PhotoEditor
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w360dp-h640dp-xhdpi", fontScale = 2f)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChangeDayTest {
    @get:Rule
    val compose = createComposeRule()

    private val days = SampleData.state.days
    private var saved: Photo? = null

    /** A tall photo dated outside the trip, on a small phone with large text. */
    private val photo = Photo("media", "ana", 1_700_000_000_000, "2023-11-14", width = 600, height = 1000)

    private fun open() {
        val media = SampleMedia(ApplicationProvider.getApplicationContext())
        compose.setContent {
            CarlosTravelsTheme {
                CompositionLocalProvider(LocalMedia provides media) {
                    PhotoEditor(photo, "Ana", OriginalState.NONE, null, {}, {}, { saved = it }, {}, {}, tripDays = days)
                }
            }
        }
    }

    private fun save() {
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun `changing the day is in sight on opening, and offers the days of the trip`() {
        open()
        compose.onNodeWithText("Cambiar día").assertExists().performClick()
        compose.onNodeWithText(Dates.full(days[0]), substring = true).performClick()
        save()
        assertEquals(days[0], saved?.day)
        assertEquals(Dates.onDay(days[0], photo.takenAt), saved?.takenAt)
    }

    @Test
    fun `any other date can be chosen after the days of the trip`() {
        open()
        compose.onNodeWithText("Cambiar día").performClick()
        compose.onNodeWithText("Otra fecha").performClick()
        // The calendar opens on the month of the photo.
        compose.onNode(hasText("20 de noviembre", substring = true) and hasAnyAncestor(isDialog())).performClick()
        compose.onNode(hasText("Guardar") and hasAnyAncestor(isDialog())).performClick()
        save()
        assertEquals("2023-11-20", saved?.day)
        assertEquals(Dates.time(photo.takenAt), Dates.time(saved!!.takenAt))
    }
}
