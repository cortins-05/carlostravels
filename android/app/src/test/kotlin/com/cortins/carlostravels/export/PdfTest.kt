package com.cortins.carlostravels.export

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.cortins.carlostravels.ui.SampleData
import com.cortins.carlostravels.ui.SampleMedia
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** Follows the cross reference table as a reader would and returns the number of pages. */
    private fun checkStructure(bytes: ByteArray): Int {
        val text = String(bytes, Charsets.ISO_8859_1)
        assertTrue(text.startsWith("%PDF-1.4"))
        assertTrue(text.endsWith("%%EOF\n"))
        val xref = text.substringAfterLast("startxref\n").substringBefore('\n').toInt()
        assertTrue(text.substring(xref).startsWith("xref\n"))
        val lines = text.substring(xref).split('\n')
        val count = lines[1].substringAfter(' ').toInt()
        for (number in 1 until count) {
            val offset = lines[2 + number].substring(0, 10).toInt()
            assertTrue("object $number", text.substring(offset).startsWith("$number 0 obj\n"))
        }
        return Regex("/Type /Pages /Count (\\d+)").find(text)!!.groupValues[1].toInt()
    }

    @Test
    fun `writes a well formed file`() {
        val out = ByteArrayOutputStream()
        PdfWriter(out).use {
            it.addPage(byteArrayOf(1, 2, 3), 10, 10)
            it.addPage(byteArrayOf(4), 10, 10)
        }
        assertEquals(2, checkStructure(out.toByteArray()))
    }

    @Test
    fun `the memory of a trip has a cover, its days and the accounts`() {
        val media = SampleMedia(context)
        val progress = mutableListOf<Int>()
        val out = ByteArrayOutputStream()
        MemoryPdf(context, media::full).write(SampleData.state, out, progress::add)
        assertTrue(checkStructure(out.toByteArray()) >= 5)
        assertEquals(100, progress.last())
        assertEquals(progress.sorted(), progress)
        System.getProperty("shotsDir")?.let { File(it).apply { mkdirs() }.resolve("recuerdo.pdf").writeBytes(out.toByteArray()) }
    }

    @Test
    fun `hundreds of photos and missing files do not stop it`() {
        val one = File(context.cacheDir, "one.jpg")
        one.outputStream().use {
            Bitmap.createBitmap(2560, 1920, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it)
        }
        val template = SampleData.state.photos.first()
        val many = (1..300).map { template.copy(id = "p$it", value = template.value.copy(mediaId = "m$it")) }
        val state = SampleData.state.copy(photos = many)
        val out = ByteArrayOutputStream()
        MemoryPdf(context, { if (it == "m7") File(context.cacheDir, "missing") else one }).write(state, out)
        // Six photos fit on a page.
        assertTrue(checkStructure(out.toByteArray()) >= 50)
    }
}
