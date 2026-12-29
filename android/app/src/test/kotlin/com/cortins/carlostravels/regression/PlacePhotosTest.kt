package com.cortins.carlostravels.regression

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.cortins.carlostravels.CarlosTravelsApp
import com.cortins.carlostravels.MainActivity
import com.cortins.carlostravels.PhotoPlace
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Place
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
import org.robolectric.shadows.ShadowContentResolver

/** Place photos and the question about dates, on the real activity and storage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "es-rES-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlacePhotosTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    /** A gallery that keeps what it is given, or takes nothing. */
    class FakeGallery : ContentProvider() {
        val saved = mutableListOf<File>()
        var full = false
        override fun onCreate() = true
        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
        override fun getType(uri: Uri) = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            if (full) return null
            saved += File.createTempFile("gallery", ".jpg")
            return Uri.parse("content://media/external_primary/images/media/${saved.size}")
        }
        override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 1
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(
            saved[uri.lastPathSegment!!.toInt() - 1], ParcelFileDescriptor.MODE_READ_WRITE,
        )
    }

    private val gallery = FakeGallery()

    @Before
    fun setUp() {
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null)
        (cache as MutableMap<*, *>).clear()
        gallery.attachInfo(compose.activity, android.content.pm.ProviderInfo().apply { authority = MediaStore.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, gallery)
    }

    private val container get() = (compose.activity.application as CarlosTravelsApp).container

    private fun has(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun await(text: String) = compose.waitUntil(10_000) { has(text) }

    private fun tap(text: String) = compose.onAllNodesWithText(text).onFirst().performClick()

    private fun type(label: String, value: String) =
        compose.onNode(hasSetTextAction() and hasText(label, substring = true)).performScrollTo().performTextInput(value)

    /** The card of the place, not the tab of its day, which carries its name too. */
    private fun openPlace() = compose.onNode(hasText("Torre") and hasClickAction() and isSelectable().not()).performClick()

    private fun trip() = runBlocking {
        container.repository.tripStateNow(container.repository.tripList().single().id)!!
    }

    /** A trip of 9 to 12 October with one place on the 10th, open on the diary of the 9th. */
    private fun newTrip(): String {
        type("Tu nombre", "Ana")
        compose.onNodeWithText("Empezar").performScrollTo().performClick()
        await("Crear un grupo")
        compose.onNodeWithText("Ahora no").performScrollTo().performClick()
        await("Nuevo viaje")
        tap("Nuevo viaje")
        type("Nombre del viaje", "Lisboa")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        await("Página en blanco")
        val id = trip().trip.id
        runBlocking {
            val value = trip().trip.value.copy(startDate = "2026-10-09", endDate = "2026-10-12")
            container.repository.put(EntityType.TRIP, id, id, value)
            container.repository.put(
                EntityType.PLACE, id, "p",
                Place("me", "Torre", 38.5, -9.5, Dates.onDay("2026-10-09", 0), "2026-10-09"),
            )
        }
        await("Torre")
        return id
    }

    private fun jpeg(name: String, day: String?, position: Boolean = false): Uri {
        val file = File(compose.activity.cacheDir, name)
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(name.hashCode() or -0x1000000) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file.path).apply {
            day?.let { setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "${it.replace('-', ':')} 17:30:00") }
            if (position) setLatLong(40.0, -3.0)
            saveAttributes()
        }
        return Uri.fromFile(file)
    }

    private fun awaitPhotos(count: Int) = compose.waitUntil(10_000) {
        trip().photos.size == count && container.importing.value == null
    }

    private fun recreate() {
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
    }

    private fun inDialog(text: String) =
        compose.onNode(hasText(text, substring = true) and hasAnyAncestor(isDialog()))

    private fun answerWith(text: String) {
        compose.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog()))
            .performScrollToNode(hasText(text, substring = true))
        inDialog(text).performClick()
        compose.waitForIdle()
    }

    private fun addOutside(id: String, vararg names: String) {
        container.addPhotos(id, "me", "2026-10-09", names.map { jpeg(it, "2019-05-03") })
        await("fuera del viaje")
    }

    @Test
    fun `photos of a place take its day, its spot only without their own, and are never asked about`() {
        val id = newTrip()
        container.addPhotos(
            id, "me", "2026-10-09",
            listOf(jpeg("a.jpg", null), jpeg("b.jpg", "2019-05-03", position = true)),
            PhotoPlace("p", 38.5, -9.5),
        )
        awaitPhotos(2)
        val photos = trip().photos.map { it.value }.sortedBy { it.lat }
        assertEquals(listOf("2026-10-09", "2026-10-09"), photos.map { it.day })
        assertEquals(listOf("p", "p"), photos.map { it.placeId })
        assertEquals(38.5, photos[0].lat!!, 0.001)
        assertEquals(40.0, photos[1].lat!!, 0.001)
        assertEquals("17:30", Dates.time(photos[1].takenAt))
        assertTrue(container.dayQuestions.value.isEmpty())
        assertEquals(2, trip().photosAt("p").size)
        // Gone with the place, they are ordinary photos of the day.
        runBlocking { container.repository.delete(EntityType.PLACE, id, "p") }
        assertTrue(trip().photos.all { trip().placeOf(it.value) == null })
        assertEquals(2, trip().photos.size)
    }

    @Test
    fun `a shot taken in the place form survives rotation and follows the place to another day`() {
        newTrip()
        openPlace()
        await("Editar lugar")
        val shot = takeShot(rotate = true)
        // Out of the cache and in the gallery before anything is saved.
        compose.waitUntil(10_000) { gallery.saved.isNotEmpty() && gallery.saved[0].length() > 0 }
        assertTrue(!shot.first.exists())
        assertArrayEquals(shot.second, gallery.saved.single().readBytes())
        await("1 foto por añadir")
        recreate()
        await("1 foto por añadir")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        awaitPhotos(1)
        val photo = trip().photos.single().value
        assertEquals("p", photo.placeId)
        assertEquals("2026-10-09", photo.day)
        assertEquals(38.5, photo.lat!!, 0.001)
        assertArrayEquals(shot.second, container.images.originalFile(photo.mediaId, "jpg").readBytes())
        assertEquals(1, gallery.saved.size)
        compose.waitUntil(10_000) { formShots().isEmpty() }

        await("Torre")
        openPlace()
        await("Editar lugar")
        compose.onNodeWithText("Cambiar día").performScrollTo().performClick()
        inDialog(Dates.full("2026-10-11")).performClick()
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        compose.waitUntil(10_000) { trip().photos.single().value.day == "2026-10-11" }
        assertEquals("p", trip().placeOf(trip().photos.single().value))
        assertEquals(Dates.time(photo.takenAt), Dates.time(trip().photos.single().value.takenAt))
    }

    @Test
    fun `discarding the form keeps its shot in the gallery and adds no photo`() {
        newTrip()
        openPlace()
        await("Editar lugar")
        val shot = takeShot()
        await("1 foto por añadir")
        compose.onNodeWithContentDescription("Cerrar").performClick()
        await("¿Descartar los cambios?")
        tap("Descartar")
        compose.waitUntil(10_000) { formShots().isEmpty() }
        assertArrayEquals(shot.second, gallery.saved.single().readBytes())
        assertTrue(trip().photos.isEmpty())
    }

    @Test
    fun `a discarded shot that the gallery cannot take is kept to try again`() {
        newTrip()
        gallery.full = true
        openPlace()
        await("Editar lugar")
        val shot = takeShot()
        await("1 foto por añadir")
        compose.onNodeWithContentDescription("Cerrar").performClick()
        await("¿Descartar los cambios?")
        tap("Descartar")
        compose.waitUntil(10_000) { container.settings.unsavedPhotos().isNotEmpty() }
        assertArrayEquals(shot.second, File(container.settings.unsavedPhotos().single().path).readBytes())
    }

    private fun formShots() = File(compose.activity.filesDir, "form-shots").listFiles().orEmpty()

    /** Takes a picture from the open place form; returns the cache file and its bytes. */
    private fun takeShot(rotate: Boolean = false): Pair<File, ByteArray> {
        compose.onNodeWithText("Hacer una foto").performScrollTo().performClick()
        compose.waitForIdle()
        val started = shadowOf(compose.activity).nextStartedActivityForResult
        @Suppress("DEPRECATION")
        val output = started.intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT)!!
        val file = File(compose.activity.cacheDir, "camera/${output.lastPathSegment}")
        file.outputStream().use {
            Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }
        val bytes = file.readBytes()
        if (rotate) recreate()
        compose.runOnUiThread {
            compose.activity.activityResultRegistry.dispatchResult(started.requestCode, Activity.RESULT_OK, null)
        }
        compose.waitForIdle()
        return file to bytes
    }

    @Test
    fun `a photo dated outside the trip is stored first, asked about, and moved where said`() {
        val id = newTrip()
        addOutside(id, "old.jpg")
        assertEquals("2026-10-09", trip().photos.single().value.day)
        assertTrue(has("La foto dice 3 may 2019, fuera del viaje."))
        recreate()
        await("¿De qué día es esta foto?")
        answerWith(Dates.full("2026-10-11"))
        compose.waitUntil(10_000) { trip().photos.single().value.day == "2026-10-11" }
        assertEquals("17:30", Dates.time(trip().photos.single().value.takenAt))
        assertTrue(!has("¿De qué día"))
    }

    @Test
    fun `the date the photo carries can be chosen`() {
        val id = newTrip()
        addOutside(id, "old.jpg")
        answerWith("La fecha de la foto")
        compose.waitUntil(10_000) { trip().photos.single().value.day == "2019-05-03" }
    }

    @Test
    fun `closing the question leaves the photo where it is`() {
        val id = newTrip()
        addOutside(id, "old.jpg")
        inDialog("Cerrar").performClick()
        compose.waitForIdle()
        assertTrue(!has("¿De qué día"))
        assertEquals("2026-10-09", trip().photos.single().value.day)
        assertTrue(container.dayQuestions.value.isEmpty())
    }

    @Test
    fun `several can share a day or be answered one by one`() {
        val id = newTrip()
        addOutside(id, "1.jpg", "2.jpg")
        answerWith(Dates.full("2026-10-12"))
        compose.waitUntil(10_000) { trip().photos.all { it.value.day == "2026-10-12" } }

        container.addPhotos(id, "me", "2026-10-09", listOf(jpeg("3.jpg", "2019-05-03"), jpeg("4.jpg", "2019-05-03")))
        await("¿De qué día son estas fotos?")
        answerWith("Una a una")
        await("Foto 1 de 2")
        recreate()
        await("Foto 1 de 2")
        answerWith(Dates.full("2026-10-10"))
        await("Foto 2 de 2")
        inDialog("Cerrar").performClick()
        compose.waitUntil(10_000) { trip().photos.count { it.value.day == "2026-10-10" } == 1 }
        assertEquals(1, trip().photos.count { it.value.day == "2026-10-09" })
    }

    @Test
    fun `the question waits until the open form is closed`() {
        val id = newTrip()
        openPlace()
        await("Editar lugar")
        container.addPhotos(id, "me", "2026-10-09", listOf(jpeg("old.jpg", "2019-05-03")))
        awaitPhotos(1)
        compose.waitForIdle()
        assertTrue(!has("¿De qué día"))
        compose.onNodeWithContentDescription("Cerrar").performClick()
        await("¿De qué día es esta foto?")
    }

    @Test
    fun `a shot just taken is never asked about, even when the trip is over`() {
        val id = newTrip()
        val file = File(jpeg("shot.jpg", "2027-03-01").path!!)
        container.addCameraPhoto(id, "me", "2026-10-09", file)
        awaitPhotos(1)
        compose.waitForIdle()
        assertEquals("2026-10-09", trip().photos.single().value.day)
        assertNull(trip().photos.single().value.placeId)
        assertTrue(container.dayQuestions.value.isEmpty())
    }
}
