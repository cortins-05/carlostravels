package com.cortins.carlostravels.ui

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.MainActivity
import com.cortins.carlostravels.R
import com.cortins.carlostravels.spanishResources
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ar-rEG-w390dp-h844dp-xhdpi", fontScale = 2f)
class SpanishNumbersTest {
    private fun sentences(context: Context) = listOf(
        context.getString(R.string.page_of, 1, 2),
        context.resources.getQuantityString(R.plurals.see_photos, 6, 6),
    )

    private val expected = listOf("página 1 de 2", "Ver las 6 fotos")

    @Test
    fun `numbers inside sentences stay Spanish on an Arabic phone, and the letter size stays`() {
        // What the PDF takes its words from.
        val app = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(expected, sentences(app.createConfigurationContext(spanishResources())))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                assertEquals(expected, sentences(it))
                assertEquals(2f, it.resources.configuration.fontScale)
            }
        }
    }
}
