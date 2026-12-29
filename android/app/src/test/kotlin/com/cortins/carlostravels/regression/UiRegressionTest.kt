package com.cortins.carlostravels.regression

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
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
import androidx.compose.ui.test.performTouchInput
import com.cortins.carlostravels.CarlosTravelsApp
import com.cortins.carlostravels.MainActivity
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.ui.components.ColorPicker
import com.cortins.carlostravels.ui.edit.OriginalViewer
import com.cortins.carlostravels.ui.theme.CarlosTravelsTheme
import com.cortins.carlostravels.ui.theme.Palette
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
class AppRegressionTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val container get() = (compose.activity.application as CarlosTravelsApp).container

    private fun has(text: String) =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun await(text: String) = compose.waitUntil(10_000) { has(text) }

    private fun tap(text: String) = compose.onAllNodesWithText(text).onFirst().performClick()

    private fun type(label: String, value: String) =
        compose.onNode(hasSetTextAction() and hasText(label, substring = true)).performScrollTo().performTextInput(value)

    private fun start() {
        type("Tu nombre", "Ana")
        compose.onNodeWithText("Empezar").performScrollTo().performClick()
        await("Crear familia")
    }

    private fun newTrip() {
        start()
        compose.onNodeWithText("Ahora no").performScrollTo().performClick()
        await("Nuevo viaje")
        tap("Nuevo viaje")
        type("Nombre del viaje", "Lisboa")
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        await("Página en blanco")
    }

    /** Makes every write fail, as a full disk would. */
    private fun breakStorage() {
        val path = compose.activity.getDatabasePath("carlos-travels.db").path
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("CREATE TRIGGER broken BEFORE INSERT ON events BEGIN SELECT RAISE(ABORT, 'disk full'); END")
        }
    }

    private fun doubleTapClose() {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Cerrar").performClick()
        compose.mainClock.advanceTimeBy(150)
        compose.onNodeWithContentDescription("Cerrar").performTouchInput { click() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun `closing twice on the first run leaves the trip list`() {
        start()
        doubleTapClose()
        await("Vuestros viajes")
    }

    @Test
    fun `closing the family screen twice leaves the trip list`() {
        start()
        compose.onNodeWithText("Ahora no").performScrollTo().performClick()
        await("Nuevo viaje")
        compose.waitForIdle()
        compose.onNodeWithText("Mi familia").performClick()
        await("Crear familia")
        doubleTapClose()
        await("Vuestros viajes")
    }

    @Test
    fun `typed text survives a save that fails`() {
        newTrip()
        tap("Añadir al diario")
        await("Nota")
        tap("Nota")
        type("¿Qué ha pasado?", "no me pierdas")
        breakStorage()
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        await("No se ha podido guardar")
        assertTrue(has("Nueva nota"))
        assertTrue(has("no me pierdas"))
    }

    @Test
    fun `a trip that cannot be created says so and keeps the form`() {
        start()
        compose.onNodeWithText("Ahora no").performScrollTo().performClick()
        await("Nuevo viaje")
        tap("Nuevo viaje")
        type("Nombre del viaje", "Lisboa")
        breakStorage()
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        await("No se ha podido guardar")
        assertTrue(has("Lisboa"))
    }

    @Test
    fun `leaving a form with changes asks first`() {
        newTrip()
        tap("Añadir al diario")
        await("Nota")
        tap("Nota")
        type("¿Qué ha pasado?", "a medias")
        compose.waitForIdle()
        assertTrue(has("a medias"))
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        await("¿Descartar los cambios?")
        tap("Cancelar")
        compose.waitForIdle()
        assertTrue(has("a medias"))
        compose.onNodeWithContentDescription("Cerrar").performClick()
        tap("Descartar")
        await("Página en blanco")
    }

    @Test
    fun `a ticket shot that cannot be saved is kept and offered again`() {
        newTrip()
        val id = runBlocking { container.repository.tripList().single().id }
        val state = runBlocking { container.repository.tripStateNow(id)!! }
        val shot = File(compose.activity.cacheDir, "camera/x.jpg").apply { parentFile!!.mkdirs() }
        val bitmap = Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        shot.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val taken = shot.readBytes()
        // The pictures can be written; recording the ticket fails.
        breakStorage()
        container.addReceipt(state, "2026-01-01", { FileInputStream(shot) }, shot)
        await("Ticket sin guardar")
        // Kept, and out of the cache: the system empties that when the phone is full.
        val kept = File(container.settings.unsavedTickets().single().path)
        assertTrue(kept.exists())
        assertArrayEquals(taken, kept.readBytes())
        assertTrue(kept.path.startsWith(compose.activity.filesDir.path))
        assertTrue(!shot.exists())
        assertTrue(File(compose.activity.filesDir, "media").listFiles().orEmpty().isEmpty())

        val path = compose.activity.getDatabasePath("carlos-travels.db").path
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DROP TRIGGER broken") }
        tap("Reintentar")
        compose.waitUntil(10_000) { !kept.exists() }
        assertTrue(container.settings.unsavedTickets().isEmpty())
        assertEquals(1, runBlocking { container.repository.tripStateNow(id)!!.receipts.size })
    }

    @Test
    fun `a camera photo that can be stored nowhere is kept and added later`() {
        newTrip()
        val id = runBlocking { container.repository.tripList().single().id }
        val shot = File(compose.activity.cacheDir, "camera/y.jpg").apply { parentFile!!.mkdirs() }
        val bitmap = Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        shot.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val taken = shot.readBytes()
        // The gallery takes nothing, and the trip cannot be written.
        val noGallery = object : android.content.ContentProvider() {
            override fun onCreate() = true
            override fun query(u: android.net.Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
            override fun getType(uri: android.net.Uri) = null
            override fun insert(uri: android.net.Uri, values: android.content.ContentValues?) = null
            override fun delete(uri: android.net.Uri, s: String?, a: Array<String>?) = 0
            override fun update(uri: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
        }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(android.provider.MediaStore.AUTHORITY, noGallery)
        breakStorage()
        container.addCameraPhoto(id, "me", "2026-01-01", shot)
        await("se volverá a intentar")
        val kept = File(container.settings.unsavedPhotos().single().path)
        assertArrayEquals(taken, kept.readBytes())
        assertTrue(kept.path.startsWith(compose.activity.filesDir.path))
        assertTrue(!shot.exists())
        // Trying again while nothing has changed keeps it.
        runBlocking { container.retryUnsavedPhotos() }
        assertArrayEquals(taken, kept.readBytes())
        assertEquals(1, container.settings.unsavedPhotos().size)

        val path = compose.activity.getDatabasePath("carlos-travels.db").path
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("DROP TRIGGER broken") }
        runBlocking { container.retryUnsavedPhotos() }
        val photo = runBlocking { container.repository.tripStateNow(id)!!.photos.single().value }
        assertEquals("2026-01-01", photo.day)
        assertEquals("me", photo.authorId)
        assertArrayEquals(taken, container.images.originalFile(photo.mediaId, photo.original!!.ext).readBytes())
        assertTrue(container.settings.unsavedPhotos().isEmpty())
        assertTrue(!kept.exists())
    }

    @Test
    fun `the currency of the accounts is fixed once there is a ticket`() {
        newTrip()
        val id = runBlocking { container.repository.tripList().single().id }
        runBlocking {
            container.repository.put(
                EntityType.RECEIPT, id, "r", com.cortins.carlostravels.domain.Receipt("m", "a", 1, "2026-01-01"),
            )
            val state = container.repository.tripStateNow(id)!!
            val draft = com.cortins.carlostravels.ui.trips.TripDraft("Lisboa", "2026-01-01", "2026-01-02", "USD", emptyList())
            container.saveTrip(state, draft)
            assertEquals("EUR", container.repository.trips().first().single().value.baseCurrency)
            assertEquals(Trip::class, container.repository.tripList().single().value::class)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComponentRegressionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the chosen colour is announced`() {
        compose.runOnUiThread { }
        val chosen = Palette.members[1]
        compose.setContent { CarlosTravelsTheme { ColorPicker(chosen) {} } }
        compose.onNodeWithContentDescription("Color 2").assertIsSelected()
        compose.onNodeWithContentDescription("Color 1").assertIsNotSelected()
    }

    @Test
    fun `a scaled down original says so`() {
        val file = File(compose.activity.cacheDir, "big.jpg")
        val bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        compose.setContent { CarlosTravelsTheme { OriginalViewer(file, pixelBudget = 100.0) {} } }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Vista reducida", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HintRegressionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `choosing the currency already chosen keeps the rate`() {
        var saved: com.cortins.carlostravels.domain.Expense? = null
        val member = com.cortins.carlostravels.domain.Record(
            "a", "t", com.cortins.carlostravels.domain.Member("Ana", "#B0413E"),
        )
        val initial = com.cortins.carlostravels.domain.Expense(
            "a", "a", "Cena", 500, "USD", "0.9", "food", "2026-01-01", listOf("a"),
        )
        val state = com.cortins.carlostravels.domain.TripState(
            com.cortins.carlostravels.domain.Record("t", "t", Trip("x", "2026-01-01", "2026-01-02", "EUR")),
            members = listOf(member),
        )
        compose.setContent {
            CarlosTravelsTheme {
                com.cortins.carlostravels.ui.edit.ExpenseEditor(
                    state, initial, "Gasto", com.cortins.carlostravels.ui.edit.Prefill.NONE, hint = null,
                    lookingForHint = false, alreadyConfirmed = false, onSave = { saved = it },
                    onDelete = null, onDiscardReceipt = null, onClose = {},
                )
            }
        }
        compose.onAllNodesWithText("USD").onFirst().performScrollTo().performClick()
        compose.onNodeWithText("Guardar").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("0.9", saved!!.rateToBase)
    }
}
