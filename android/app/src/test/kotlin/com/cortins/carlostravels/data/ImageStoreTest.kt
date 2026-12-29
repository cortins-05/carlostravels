package com.cortins.carlostravels.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.data.media.ImageMath
import com.cortins.carlostravels.data.media.ImageStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = ImageStore(context, spareBytes = 0, usableSpace = { Long.MAX_VALUE })

    private fun storedFiles(): List<File> = listOf("media", "thumbs", "originals")
        .flatMap { File(context.filesDir, it).listFiles()?.toList().orEmpty() }

    /** A JPEG with EXIF data and some bytes after the image, which re-encoding would lose. */
    private fun camera(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.RED)
        val file = File(context.cacheDir, "source.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:10:10 11:05:00")
            setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "+01:00")
            setLatLong(38.6916, -9.2160)
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        return file.readBytes() + Random(1).nextBytes(200_000)
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun `keeps the original byte for byte with its hash, and a reduced copy`() {
        val bytes = camera(3000, 2000)
        val image = store.import("image/jpeg", keepOriginal = true) { ByteArrayInputStream(bytes) }!!
        val original = image.original!!

        val stored = store.originalFile(image.mediaId, original.ext)
        assertArrayEquals(bytes, stored.readBytes())
        assertEquals(sha256(bytes), original.sha256)
        assertEquals(sha256(bytes), ImageStore.sha256(stored))
        assertEquals(bytes.size.toLong(), original.bytes)
        assertEquals("jpg", original.ext)
        assertEquals("image/jpeg", original.mime)

        // The reduced copy is upright, at most 2560 px, and has a thumbnail.
        assertEquals(1707 to 2560, image.width to image.height)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(store.file(image.mediaId).path, bounds)
        assertEquals(1707 to 2560, bounds.outWidth to bounds.outHeight)
        assertEquals(3, storedFiles().size)

        assertEquals("2026-10-10", image.info.day)
        assertEquals(1791626700000, image.info.takenAt)
        assertEquals(38.6916, image.info.lat!!, 1e-4)
        assertEquals(-9.2160, image.info.lng!!, 1e-4)
    }

    @Test
    fun `tickets keep only the reduced version`() {
        val image = store.import(null, keepOriginal = false) { ByteArrayInputStream(camera(100, 80)) }!!
        assertNull(image.original)
        assertEquals(2, storedFiles().size)
    }

    @Test
    fun `a source that fails half way leaves nothing`() {
        val bytes = camera(400, 300)
        val failing = {
            object : InputStream() {
                private val inner = ByteArrayInputStream(bytes)
                private var served = 0
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (served > 50_000) throw IOException("gone")
                    return inner.read(b, off, minOf(len, 4096)).also { served += it }
                }
            }
        }
        assertNull(store.import("image/jpeg", keepOriginal = true, failing))
        assertEquals(emptyList<File>(), storedFiles())
    }

    @Test
    fun `running out of space leaves nothing`() {
        var free = 150_000L
        val small = ImageStore(context, spareBytes = 0, usableSpace = { free.also { free -= 64 * 1024 } })
        assertNull(small.import("image/jpeg", keepOriginal = true) { ByteArrayInputStream(camera(400, 300)) })
        assertEquals(emptyList<File>(), storedFiles())
    }

    @Test
    fun `not an image leaves nothing`() {
        assertNull(store.import("image/jpeg", keepOriginal = true) { ByteArrayInputStream(ByteArray(100)) })
        assertEquals(emptyList<File>(), storedFiles())
    }

    @Test
    fun `discarding removes every copy and interrupted ones are cleaned up`() {
        val image = store.import("image/jpeg", keepOriginal = true) { ByteArrayInputStream(camera(100, 80)) }
        assertNotNull(image)
        store.discard(image!!)
        File(context.filesDir, "originals/dead.part").writeText("x")
        store.cleanUpPartial()
        assertEquals(emptyList<File>(), storedFiles())
    }

    @Test
    fun `type of the original`() {
        assertEquals("image/heic" to "heic", ImageStore.imageType("image/heic", null))
        assertEquals("image/png" to "png", ImageStore.imageType(null, "image/png"))
        assertEquals("image/jpeg" to "jpg", ImageStore.imageType("application/octet-stream", "image/jpeg"))
    }

    @Test
    fun `downscaling arithmetic`() {
        assertEquals(1, ImageMath.sampleSize(4000, 3000, 2560))
        assertEquals(2, ImageMath.sampleSize(8000, 6000, 2560))
        assertEquals(2560 to 1920, ImageMath.fit(4000, 3000, 2560))
        assertEquals(800 to 600, ImageMath.fit(800, 600, 2560))
    }
}
