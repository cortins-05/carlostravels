package com.cortins.carlostravels.regression

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import com.cortins.carlostravels.CarlosTravelsApp
import com.cortins.carlostravels.MainActivity
import com.cortins.carlostravels.UiEvent
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.EntityType
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The whole app against what a phone does to it: recreated screens, other apps, bad storage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EdgeCaseAppTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    /** Each test has its own storage folder, and the provider remembers the first one it saw. */
    @Before
    fun forgetProviderPaths() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null)
        (cache as MutableMap<*, *>).clear()
    }

    private val app get() = compose.activity.application as CarlosTravelsApp
    private val container get() = app.container

    private fun has(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun await(text: String) = compose.waitUntil(10_000) { has(text) }

    private fun tap(text: String) = compose.onAllNodesWithText(text).onFirst().performClick()

    private fun type(label: String, value: String) =
        compose.onNode(hasSetTextAction() and hasText(label, substring = true)).performScrollTo().performTextInput(value)

    private fun newTrip() {
        type("Tu nombre", "Ana")
        compose.onNodeWithText("Empezar").performScrollTo().performClick()
        await("Crear un grupo")
        compose.onNodeWithText("Ahora no").performScrollTo().performClick()
        await("Nuevo viaje")
        tap("Nuevo viaje")
        type("Nombre del viaje", "Lisboa")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        await("Página en blanco")
    }

    private fun trip() = runBlocking {
        container.repository.tripStateNow(container.repository.tripList().single().id)!!
    }

    /** What the system does with "Don't keep activities", or after killing the app in the background. */
    private fun recreate() {
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
    }

    /** What the system does when another app sends this one something while it is open. */
    private fun deliver(intent: Intent) {
        val onNewIntent = Activity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java)
        onNewIntent.isAccessible = true
        compose.runOnUiThread {
            val launched = compose.activity.intent
            onNewIntent.invoke(compose.activity, intent)
            // The test rule recognises its activity by the intent that started it.
            compose.activity.intent = launched
        }
        compose.waitForIdle()
    }

    private class Shot(val file: File, val requestCode: Int, val bytes: ByteArray)

    /** Opens the camera from the diary and plays the camera app: a picture lands in the file asked for. */
    private fun openCamera(): Shot {
        tap("Añadir al diario")
        await("Foto")
        tap("Foto")
        await("Hacer una foto")
        tap("Hacer una foto")
        compose.waitForIdle()
        val started = shadowOf(compose.activity).nextStartedActivityForResult
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, started.intent.action)
        @Suppress("DEPRECATION")
        val output = started.intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)!!
        val file = File(compose.activity.cacheDir, "camera/${output.lastPathSegment}")
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return Shot(file, started.requestCode, file.readBytes())
    }

    private fun cameraReturns(shot: Shot, result: Int) {
        compose.runOnUiThread { compose.activity.activityResultRegistry.dispatchResult(shot.requestCode, result, null) }
        compose.waitForIdle()
    }

    @Test
    fun `a photo taken while the screen was destroyed behind the camera is still added, byte for byte`() {
        newTrip()
        val shot = openCamera()
        recreate()
        cameraReturns(shot, Activity.RESULT_OK)
        compose.waitUntil(10_000) { trip().photos.size == 1 }
        val photo = trip().photos.single().value
        assertArrayEquals(shot.bytes, container.images.originalFile(photo.mediaId, photo.original!!.ext).readBytes())
        assertEquals(shot.bytes.size.toLong(), photo.original!!.bytes)
        assertTrue(container.images.file(photo.mediaId).exists())
    }

    @Test
    fun `a photo on the wrong day is moved by hand, and its file stays as the camera wrote it`() {
        newTrip()
        // Four days from today, so that there is another day to move it to.
        val today = java.time.LocalDate.now()
        val last = today.plusDays(3).toString()
        runBlocking {
            val value = trip().trip.value.copy(startDate = today.toString(), endDate = last)
            container.repository.put(EntityType.TRIP, trip().trip.id, trip().trip.id, value)
        }
        await("página 1 de 4")
        val shot = openCamera()
        // Taken, says the camera, long before the trip.
        ExifInterface(shot.file.path).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2020:03:05 14:30:00")
            saveAttributes()
        }
        val written = shot.file.readBytes()
        cameraReturns(shot, Activity.RESULT_OK)
        compose.waitUntil(10_000) { trip().photos.size == 1 }
        val before = trip().photos.single().value
        // A camera with a wrong clock does not add a page years away, nor is it asked about.
        assertEquals(today.toString(), before.day)
        assertEquals("14:30", Dates.time(before.takenAt))
        compose.onNodeWithContentDescription("Foto de Ana").performClick()
        await("Cambiar día")
        tap("Cambiar día")
        await("Otra fecha")
        compose.onNodeWithText(Dates.full(last), substring = true).performClick()
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        compose.waitUntil(10_000) { trip().photos.single().value.day == last }

        val after = trip().photos.single().value
        assertEquals(before.copy(day = last, takenAt = Dates.onDay(last, before.takenAt)), after)
        assertEquals("14:30", Dates.time(after.takenAt))
        val original = container.images.originalFile(after.mediaId, after.original!!.ext)
        assertArrayEquals(written, original.readBytes())
        assertEquals("2020:03:05 14:30:00", ExifInterface(original.path).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        // The diary is on the day it went to, also once the screen is made again.
        await("página 4 de 4")
        compose.onNodeWithContentDescription("Foto de Ana").assertExists()
        recreate()
        // The trip is read again from the database.
        await("página 4 de 4")
        compose.onNodeWithContentDescription("Foto de Ana").assertExists()
    }

    @Test
    fun `leaving the camera without a picture adds nothing and leaves no file`() {
        newTrip()
        val shot = openCamera()
        recreate()
        cameraReturns(shot, Activity.RESULT_CANCELED)
        compose.waitUntil(10_000) { !shot.file.exists() }
        assertTrue(trip().photos.isEmpty())
        assertTrue(File(compose.activity.filesDir, "media").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `an invitation sent by another app in the middle of a note does not lose what was typed`() {
        newTrip()
        tap("Añadir al diario")
        await("Nota")
        tap("Nota")
        type("¿Qué ha pasado?", "no me pierdas")
        compose.waitForIdle()

        val link = "carlostravels://unirse?v=1&f=3f2b8c1a-9d4e-4a6b-8c2f-1e5d7a9b0c3d&n=Intrusos"
        val intent = Intent(Intent.ACTION_VIEW, link.toUri()).setClass(app, MainActivity::class.java)
        deliver(intent)
        await("¿Unirte a la familia «Intrusos»?")
        compose.onNodeWithText("Cancelar").performScrollTo().performClick()
        compose.waitForIdle()
        assertNull(container.settings.groups.value.firstOrNull())
        compose.onNodeWithContentDescription("Cerrar").performClick()
        await("no me pierdas")
        assertTrue(has("Nueva nota"))
    }

    @Test
    fun `links that are not invitations are ignored`() {
        for (link in listOf("carlostravels://borrar?todo=1", "https://example.com/#v=1", "file:///data/data/x", "content://com.cortins.carlostravels.files/export/x.pdf")) {
            val intent = Intent(Intent.ACTION_VIEW, link.toUri()).setClass(app, MainActivity::class.java)
            deliver(intent)
            compose.waitForIdle()
        }
        val other = Intent(Intent.ACTION_SEND).setClass(app, MainActivity::class.java)
            .putExtra(Intent.EXTRA_TEXT, "carlostravels://unirse?v=1&f=3f2b8c1a-9d4e-4a6b-8c2f-1e5d7a9b0c3d&n=X")
        deliver(other)
        compose.waitForIdle()
        // Only the unknown path reaches the family screen, where it is refused; nothing is joined.
        assertNull(container.settings.groups.value.firstOrNull())
        assertFalse(has("¿Unirte"))
    }

    @Test
    fun `tapping twice on the camera button opens one camera`() {
        newTrip()
        tap("Gastos")
        await("Fotografiar un ticket")
        compose.onNodeWithText("Fotografiar un ticket").performClick().performClick()
        compose.waitForIdle()
        val shadow = shadowOf(compose.activity)
        val first = shadow.nextStartedActivityForResult
        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, first.intent.action)
        // A second camera on top would leave one of the two shots without anyone to collect it.
        assertNull(shadow.nextStartedActivityForResult)
    }

    @Test
    fun `a keepsake that is ready while the app is out of sight is offered on return`() {
        newTrip()
        val shadow = shadowOf(compose.activity)
        while (shadow.nextStartedActivity != null) Unit
        val pdf = File(compose.activity.cacheDir, "export/Lisboa.pdf").apply {
            parentFile!!.mkdirs()
            writeText("%PDF-1.4")
        }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        container.events.trySend(UiEvent.Share(pdf))
        compose.waitForIdle()
        // The system would have refused it, and the person would never have seen it.
        assertNull(shadow.nextStartedActivity)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        val chooser = shadow.nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("application/pdf", send.type)
        assertNull(shadow.nextStartedActivity)
    }

    @Test
    fun `damaged data is announced until the person has read it`() {
        newTrip()
        container.settings.setDatabaseDamaged(true)
        await("estaban dañados")
        // Neither back nor a new screen makes it go away unread.
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        recreate()
        await("estaban dañados")
        tap("Entendido")
        compose.waitUntil(10_000) { !has("estaban dañados") }
        assertFalse(container.settings.databaseDamaged.value)
        recreate()
        assertFalse(has("estaban dañados"))
    }
}
