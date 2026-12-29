package com.cortins.carlostravels.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.CarlosTravelsApp
import com.cortins.carlostravels.UiEvent
import com.cortins.carlostravels.data.media.ImageStore
import com.cortins.carlostravels.domain.EntityType
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoImportTest {
    private val context = ApplicationProvider.getApplicationContext<CarlosTravelsApp>()
    private val store = ImageStore(context, spareBytes = 0, usableSpace = { Long.MAX_VALUE })

    private fun storedFiles(): List<String> = listOf("media", "thumbs", "originals")
        .flatMap { folder -> File(context.filesDir, folder).walk().filter { it.isFile }.map { "$folder/${it.name}" }.toList() }

    /** Four coloured quadrants: red, green on top; blue, yellow below. */
    private fun quadrants(exif: ExifInterface.() -> Unit = {}): ByteArray {
        val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW).forEachIndexed { index, color ->
            paint.color = color
            val x = (index % 2) * 60f
            val y = (index / 2) * 40f
            canvas.drawRect(x, y, x + 60, y + 40, paint)
        }
        val file = File(context.cacheDir, "quadrants.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        ExifInterface(file.path).apply { exif(); saveAttributes() }
        return file.readBytes()
    }

    private fun import(bytes: ByteArray) = store.import("image/jpeg", keepOriginal = true) { ByteArrayInputStream(bytes) }

    private fun corners(file: File): String {
        val bitmap = BitmapFactory.decodeFile(file.path)
        fun name(x: Int, y: Int): Char {
            val pixel = bitmap.getPixel(x, y)
            val r = Color.red(pixel) > 128
            val g = Color.green(pixel) > 128
            return if (r && g) 'Y' else if (r) 'R' else if (g) 'G' else 'B'
        }
        val (w, h) = bitmap.width to bitmap.height
        return "${name(w / 4, h / 4)}${name(3 * w / 4, h / 4)}${name(w / 4, 3 * h / 4)}${name(3 * w / 4, 3 * h / 4)}"
    }

    @Test
    fun `every EXIF orientation ends upright in the reduced copy and the thumbnail`() {
        // Top left, top right, bottom left, bottom right, as the EXIF standard defines each value.
        val expected = mapOf(
            1 to "RGBY", 2 to "GRYB", 3 to "YBGR", 4 to "BYRG",
            5 to "RBGY", 6 to "BRYG", 7 to "YGBR", 8 to "GYRB",
            // Nonsense values are left as stored.
            0 to "RGBY", 9 to "RGBY", 4000 to "RGBY",
        )
        for ((orientation, corners) in expected) {
            val bytes = quadrants { setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString()) }
            val image = import(bytes)!!
            assertEquals("orientation $orientation", corners, corners(store.file(image.mediaId)))
            assertEquals("thumbnail $orientation", corners, corners(store.thumbnail(image.mediaId)))
            val turned = orientation in 5..8
            assertEquals("size $orientation", if (turned) 80 to 120 else 120 to 80, image.width to image.height)
            assertArrayEquals(bytes, store.originalFile(image.mediaId, "jpg").readBytes())
        }
    }

    private fun encoded(format: Bitmap.CompressFormat, paint: (Bitmap) -> Unit): ByteArray {
        val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).also(paint)
        return java.io.ByteArrayOutputStream().also { bitmap.compress(format, 100, it) }.toByteArray()
    }

    @Test
    fun `a transparent picture goes on white, not black, and keeps its original`() {
        // A sticker or a screenshot with transparency: JPEG would paint the empty part black.
        val png = encoded(Bitmap.CompressFormat.PNG) { bitmap ->
            Canvas(bitmap).drawRect(0f, 0f, 60f, 80f, Paint().apply { color = Color.RED })
        }
        val image = store.import("image/png", keepOriginal = true) { ByteArrayInputStream(png) }!!
        assertEquals("png", image.original!!.ext)
        assertArrayEquals(png, store.originalFile(image.mediaId, "png").readBytes())
        for (file in listOf(store.file(image.mediaId), store.thumbnail(image.mediaId))) {
            val reduced = BitmapFactory.decodeFile(file.path)
            val painted = reduced.getPixel(reduced.width / 4, reduced.height / 2)
            val empty = reduced.getPixel(3 * reduced.width / 4, reduced.height / 2)
            assertTrue("painted", Color.red(painted) > 200 && Color.green(painted) < 60)
            assertTrue("empty is white", Color.red(empty) > 240 && Color.green(empty) > 240 && Color.blue(empty) > 240)
        }
    }

    @Test
    fun `odd shapes and formats are added without distortion`() {
        // A panorama, a strip one pixel wide, WebP: each keeps its proportions and its bytes.
        val shapes = listOf(6000 to 40, 1 to 3000, 2561 to 2561, 1 to 1)
        for ((width, height) in shapes) {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
            val bytes = java.io.ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 60, it) }.toByteArray()
            bitmap.recycle()
            val image = import(bytes)!!
            val longest = maxOf(width, height).coerceAtMost(ImageStore.MAX_SIDE)
            assertEquals("$width x $height", longest, maxOf(image.width, image.height))
            assertTrue("$width x $height", minOf(image.width, image.height) >= 1)
            assertArrayEquals(bytes, store.originalFile(image.mediaId, "jpg").readBytes())
            val reduced = BitmapFactory.decodeFile(store.file(image.mediaId).path)
            assertEquals(image.width to image.height, reduced.width to reduced.height)
        }
        val webp = encoded(Bitmap.CompressFormat.WEBP_LOSSLESS) { it.eraseColor(Color.GREEN) }
        val image = store.import(null, keepOriginal = true) { ByteArrayInputStream(webp) }!!
        assertEquals("webp", image.original!!.ext)
        assertEquals("image/webp", image.original!!.mime)

        // The smallest GIF there is: one transparent pixel.
        val gif = "GIF89a".toByteArray() + intArrayOf(
            1, 0, 1, 0, 0x80, 0, 0, 0xFF, 0xFF, 0xFF, 0, 0, 0, 0x21, 0xF9, 4, 1, 0, 0, 0, 0,
            0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 2, 0x44, 1, 0, 0x3B,
        ).map { it.toByte() }
        val still = store.import("image/gif", keepOriginal = true) { ByteArrayInputStream(gif) }!!
        assertEquals("gif", still.original!!.ext)
        assertArrayEquals(gif, store.originalFile(still.mediaId, "gif").readBytes())
        assertEquals(1 to 1, still.width to still.height)
    }

    @Test
    fun `dates that cannot be right are ignored`() {
        for (date in listOf("0000:00:00 00:00:00", "    :  :     :  :  ", "2026:13:40 99:99:99", "ayer", "")) {
            val info = import(quadrants { setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date) })!!.info
            assertNull("'$date'", info.takenAt)
            assertNull("'$date'", info.day)
        }
        val info = import(
            quadrants {
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:10:10 11:05:00")
                setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "+99:99")
            },
        )!!.info
        assertEquals("2026-10-10", info.day)
    }

    @Test
    fun `a camera with a reset clock does not send the photo back to 1970`() {
        // iOS rejects years up to 1970; such a day would add a 1970 page to the diary.
        val info = import(quadrants { setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "1970:01:01 00:00:00") })!!.info
        assertNull(info.day)
    }

    private fun gps(lat: String, lng: String) = quadrants {
        setAttribute(ExifInterface.TAG_GPS_LATITUDE, lat)
        setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
        setAttribute(ExifInterface.TAG_GPS_LONGITUDE, lng)
        setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
    }

    @Test
    fun `a position of zero zero means no position`() {
        val info = import(gps("0/1,0/1,0/1", "0/1,0/1,0/1"))!!.info
        assertNull(info.lat)
        assertNull(info.lng)
    }

    @Test
    fun `a position written as 0 divided by 0 is not a position`() {
        val info = import(gps("0/0,0/0,0/0", "0/0,0/0,0/0"))!!.info
        assertEquals(null to null, info.lat to info.lng)
    }

    @Test
    fun `a position outside the planet is not a position`() {
        val info = import(gps("200/1,0/1,0/1", "500/1,0/1,0/1"))!!.info
        assertEquals(null to null, info.lat to info.lng)
    }

    @Test
    fun `a failure at any step leaves no file behind`() {
        val bytes = quadrants()
        assertNull(store.import("image/jpeg", true) { throw IOException("cannot open") })
        assertNull(store.import("image/jpeg", true) { throw SecurityException("permission gone") })
        assertNull(
            store.import("image/jpeg", true) {
                object : InputStream() {
                    override fun read(): Int = throw IOException("dies at once")
                }
            },
        )
        assertEquals(emptyList<String>(), storedFiles())

        // The reduced copy, then the thumbnail, cannot be written.
        for (blocked in listOf("media", "thumbs")) {
            val folder = File(context.filesDir, blocked)
            folder.deleteRecursively()
            folder.writeText("not a folder")
            assertNull(blocked, import(bytes))
            folder.delete()
            assertEquals(blocked, emptyList<String>(), storedFiles())
        }
    }

    @Test
    fun `a picture too large for the memory left is a photo that failed, not a closed app`() {
        assertNull(store.import("image/jpeg", true) { throw OutOfMemoryError("too large") })
        val bytes = quadrants()
        var reads = 0
        assertNull(
            store.import("image/jpeg", true) {
                object : ByteArrayInputStream(bytes) {
                    override fun read(b: ByteArray): Int = if (reads++ > 0) throw OutOfMemoryError("later") else super.read(b)
                }
            },
        )
        assertEquals(emptyList<String>(), storedFiles())
    }

    @Test
    fun `a truncated or damaged file is either refused cleanly or keeps its original intact`() {
        val bytes = quadrants()
        for (length in listOf(0, 1, 2, 20, bytes.size / 4, bytes.size / 2, bytes.size - 2)) {
            val part = bytes.copyOf(length)
            val before = storedFiles()
            val image = import(part)
            if (image == null) {
                assertEquals("length $length", before, storedFiles())
            } else {
                assertArrayEquals(part, store.originalFile(image.mediaId, image.original!!.ext).readBytes())
                assertTrue(store.file(image.mediaId).length() > 0)
            }
        }
    }

    // The whole path of adding photos, with the real container and database.

    private fun <T> waitFor(block: suspend () -> T?): T = runBlocking {
        withTimeout(20_000) {
            var value = block()
            while (value == null) {
                delay(20)
                value = block()
            }
            value
        }
    }

    private fun add(vararg sources: Pair<String, ByteArray?>): Pair<TripState, Int> {
        val container = context.container
        runBlocking {
            container.repository.put(EntityType.TRIP, "t", "t", Trip("x", "2026-10-09", "2026-10-09", "EUR"))
        }
        val uris = sources.map { (name, bytes) ->
            val file = File(context.cacheDir, name)
            if (bytes != null) file.writeBytes(bytes)
            Uri.fromFile(file)
        }
        container.addPhotos("t", "me", "2026-10-09", uris)
        waitFor { if (container.importing.value == null) runBlocking { delay(300); Unit } else null }
        waitFor { if (container.importing.value == null) Unit else null }
        var failed = 0
        while (true) {
            val event = container.events.tryReceive().getOrNull() ?: break
            if (event is UiEvent.PhotosFailed) failed += event.count
        }
        return runBlocking { container.repository.tripStateNow("t")!! } to failed
    }

    private fun age(hours: Int) = File(context.filesDir, ".").walkTopDown().filter { it.isFile }
        .forEach { it.setLastModified(System.currentTimeMillis() - hours * 3_600_000L) }

    private fun abandoned(): List<File> {
        val id = java.util.UUID.randomUUID().toString()
        return listOf("media/$id.jpg", "thumbs/$id.jpg", "originals/$id.heic").map {
            File(context.filesDir, it).apply {
                parentFile!!.mkdirs()
                writeText("left by a process that died")
            }
        }
    }

    @Test
    fun `files of a photo that was never recorded are removed, and nothing else ever is`() {
        val container = context.container
        val (state, _) = add("one.jpg" to quadrants(), "two.jpg" to quadrants())
        val kept = storedFiles()
        assertEquals(6, kept.size)
        val old = abandoned()
        age(hours = 48)
        val recent = abandoned()
        val foreign = File(context.filesDir, "media/not-one-of-ours.jpg").apply { writeText("x") }
        foreign.setLastModified(1_000)

        assertEquals(3, runBlocking { container.removeUnrecordedMedia() })
        assertTrue(old.none { it.exists() })
        // Too new to tell from an import that is still running.
        assertTrue(recent.all { it.exists() })
        assertTrue(foreign.exists())
        assertTrue(storedFiles().containsAll(kept))

        // A deleted photo and a replaced one keep their files: the app never deletes an original.
        runBlocking {
            val first = state.photos.first()
            container.repository.delete(EntityType.PHOTO, "t", first.id)
            val second = state.photos.last()
            container.repository.put(EntityType.PHOTO, "t", second.id, second.value.copy(mediaId = "elsewhere"))
        }
        age(hours = 24 * 400)
        // Only the three that were too new before.
        assertEquals(3, runBlocking { container.removeUnrecordedMedia() })
        assertTrue(recent.none { it.exists() })
        assertTrue(storedFiles().containsAll(kept))
        assertEquals(kept.size + 1, storedFiles().size)
    }

    @Test
    fun `nothing is removed when the database is not the one the photos were written for`() {
        val container = context.container
        add("one.jpg" to quadrants())
        abandoned()
        age(hours = 48)
        val all = storedFiles()
        // A damaged database was set aside: the new one knows no photo at all.
        container.settings.setDatabaseDamaged(true)
        assertEquals(0, runBlocking { container.removeUnrecordedMedia() })
        container.settings.setDatabaseDamaged(false)
        val aside = File(context.getDatabasePath("carlos-travels.db").parentFile, "carlos-travels.db.damaged-1")
        aside.writeText("x")
        assertEquals(0, runBlocking { container.removeUnrecordedMedia() })
        assertEquals(all, storedFiles())
        aside.delete()
        // A clock set back makes files look as if they came from the future.
        File(context.filesDir, ".").walkTopDown().filter { it.isFile }
            .forEach { it.setLastModified(System.currentTimeMillis() + 86_400_000L * 30) }
        assertEquals(0, runBlocking { container.removeUnrecordedMedia() })
        assertEquals(all, storedFiles())
    }

    @Test
    fun `a log with nothing in it says nothing about the files`() {
        abandoned()
        age(hours = 48)
        assertEquals(0, runBlocking { context.container.removeUnrecordedMedia() })
        assertEquals(3, storedFiles().size)
    }

    @Test
    fun `one bad file among several does not stop the others`() {
        val (state, failed) = add(
            "one.jpg" to quadrants(), "bad.jpg" to ByteArray(300) { 1 }, "gone.jpg" to null, "two.jpg" to quadrants(),
        )
        assertEquals(2, state.photos.size)
        assertEquals(2, failed)
        assertEquals("three files per good photo and nothing else", 6, storedFiles().size)
    }

    @Test
    fun `a photo with an unreadable position is still added`() {
        val (state, failed) = add("nan.jpg" to gps("0/0,0/0,0/0", "0/0,0/0,0/0"))
        assertEquals("failed=$failed", 1, state.photos.size)
    }
}
