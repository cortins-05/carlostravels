package com.cortins.carlostravels.regression

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.AppContainer
import java.io.File
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What starts with the app must not depend on how long the rest takes to be ready. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SlowStartTest {
    private class SlowPhone(base: Context) : ContextWrapper(base) {
        override fun getSharedPreferences(name: String, mode: Int) =
            super.getSharedPreferences(name, mode).also { if (name == "connection") Thread.sleep(1000) }
    }

    @Test
    fun `shots left by a closed form are looked after on a slow phone`() {
        val context = SlowPhone(ApplicationProvider.getApplicationContext())
        File(context.filesDir, "form-shots").apply { mkdirs() }.resolve("shot.jpg").apply {
            writeText("shot")
            setLastModified(System.currentTimeMillis() - 48 * 3_600_000L)
        }
        val container = AppContainer(context)
        Thread.sleep(1000)
        // A failure of the start up work is told as "it could not be saved".
        assertNull(container.events.tryReceive().getOrNull())
    }
}
