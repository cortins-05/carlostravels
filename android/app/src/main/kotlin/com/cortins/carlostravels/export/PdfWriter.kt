package com.cortins.carlostravels.export

import java.io.Closeable
import java.io.OutputStream
import java.util.Locale

/**
 * A minimal PDF made of one JPEG per page, written as it goes. Memory use does not grow with the
 * number of pages, unlike android.graphics.pdf.PdfDocument, which keeps every page until the end.
 */
class PdfWriter(private val out: OutputStream) : Closeable {
    private var position = 0L
    private val offsets = mutableMapOf<Int, Long>()
    private val pages = mutableListOf<Int>()
    private var nextObject = FIRST_FREE_OBJECT
    private var finished = false

    init {
        write("%PDF-1.4\n")
    }

    fun addPage(jpeg: ByteArray, widthPx: Int, heightPx: Int) {
        val image = nextObject++
        val content = nextObject++
        val page = nextObject++
        begin(image)
        write(
            "<< /Type /XObject /Subtype /Image /Width $widthPx /Height $heightPx /ColorSpace /DeviceRGB " +
                "/BitsPerComponent 8 /Filter /DCTDecode /Length ${jpeg.size} >>\nstream\n",
        )
        write(jpeg)
        write("\nendstream\nendobj\n")

        val draw = "q $PAGE_WIDTH 0 0 $PAGE_HEIGHT 0 0 cm /Im Do Q"
        begin(content)
        write("<< /Length ${draw.length} >>\nstream\n$draw\nendstream\nendobj\n")

        begin(page)
        write(
            "<< /Type /Page /Parent $PAGES_OBJECT 0 R /MediaBox [0 0 $PAGE_WIDTH $PAGE_HEIGHT] " +
                "/Resources << /XObject << /Im $image 0 R >> >> /Contents $content 0 R >>\nendobj\n",
        )
        pages += page
    }

    override fun close() {
        if (finished) return
        finished = true
        begin(CATALOG_OBJECT)
        write("<< /Type /Catalog /Pages $PAGES_OBJECT 0 R >>\nendobj\n")
        begin(PAGES_OBJECT)
        write("<< /Type /Pages /Count ${pages.size} /Kids [${pages.joinToString(" ") { "$it 0 R" }}] >>\nendobj\n")
        val xref = position
        write("xref\n0 $nextObject\n0000000000 65535 f \n")
        for (number in 1 until nextObject) {
            write(String.format(Locale.ROOT, "%010d 00000 n \n", offsets.getValue(number)))
        }
        write("trailer\n<< /Size $nextObject /Root $CATALOG_OBJECT 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.flush()
    }

    private fun begin(number: Int) {
        offsets[number] = position
        write("$number 0 obj\n")
    }

    private fun write(text: String) = write(text.toByteArray(Charsets.ISO_8859_1))

    private fun write(bytes: ByteArray) {
        out.write(bytes)
        position += bytes.size
    }

    companion object {
        /** A4 in points. */
        const val PAGE_WIDTH = 595
        const val PAGE_HEIGHT = 842
        private const val CATALOG_OBJECT = 1
        private const val PAGES_OBJECT = 2
        private const val FIRST_FREE_OBJECT = 3
    }
}
