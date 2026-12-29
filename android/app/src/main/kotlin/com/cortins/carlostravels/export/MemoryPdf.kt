package com.cortins.carlostravels.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import com.cortins.carlostravels.R
import com.cortins.carlostravels.spanishResources
import com.cortins.carlostravels.data.media.ImageMath
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Ledger
import com.cortins.carlostravels.domain.Money
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Record
import com.cortins.carlostravels.domain.TripState
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max

/**
 * The memory of a trip as a PDF: cover, each day's photos, notes and places, then the accounts.
 * One page is drawn at a time and one photo is decoded at a time.
 */
class MemoryPdf(base: Context, private val photoFile: (String) -> File) {
    private val context = base.createConfigurationContext(spanishResources())


    fun write(
        state: TripState,
        out: OutputStream,
        progress: (Int) -> Unit = {},
        checkCancelled: () -> Unit = {},
    ) {
        val pages = Pages(PdfWriter(out))
        try {
            cover(pages, state)
            val days = state.days.filter { day ->
                state.photos.any { it.value.day == day } || state.notes.any { it.value.day == day } ||
                    state.places.any { it.value.day == day }
            }
            days.forEachIndexed { index, day ->
                checkCancelled()
                day(pages, state, day, checkCancelled)
                progress((index + 1) * 95 / days.size)
            }
            accounts(pages, state)
            pages.finish()
            progress(100)
        } catch (e: CancellationException) {
            throw e
        } finally {
            pages.release()
        }
    }

    private fun text(size: Float, color: Int = INK, resource: Int = R.font.nunito_sans, weight: Int = 500) =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            this.color = color
            typeface = ResourcesCompat.getFont(context, resource) ?: Typeface.DEFAULT
            fontVariationSettings = "'wght' $weight"
        }

    private val title by lazy { text(84f, resource = R.font.bricolage_grotesque, weight = 800) }
    private val heading by lazy { text(46f, TEAL, R.font.bricolage_grotesque, 800) }
    private val body by lazy { text(27f) }
    private val bold by lazy { text(27f, weight = 800) }
    private val hand by lazy { text(34f, resource = R.font.caveat, weight = 600) }

    private fun cover(pages: Pages, state: TripState) {
        val trip = state.trip.value
        pages.paragraph(trip.name, title, gap = 8)
        pages.paragraph(Dates.range(trip.startDate, trip.endDate), bold)
        pages.paragraph(state.members.joinToString { it.value.name }, body, gap = 24)
        val first = state.photos.firstOrNull { photoFile(it.value.mediaId).exists() } ?: return
        pages.ensure(900)
        photo(pages.canvas, first.value.mediaId, RectF(MARGIN, pages.y, PAGE_W - MARGIN, pages.y + 880))
        pages.y += 900
    }

    private fun day(pages: Pages, state: TripState, day: String, checkCancelled: () -> Unit) {
        val label = "${Dates.weekday(day)} ${Dates.short(day).substringAfter(' ')}" +
            state.dayPlace(day)?.let { " · $it" }.orEmpty()
        pages.newPage()
        pages.paragraph(label, heading, gap = 20)

        val cellW = (PAGE_W - 2 * MARGIN - GAP) / 2
        state.photos.filter { it.value.day == day }.chunked(2).forEach { row ->
            checkCancelled()
            pages.ensure(CELL_H + CAPTION_H)
            row.forEachIndexed { column, record ->
                val left = MARGIN + column * (cellW + GAP)
                photo(pages.canvas, record.value.mediaId, RectF(left, pages.y, left + cellW, pages.y + CELL_H))
                caption(pages.canvas, state, record, left, pages.y + CELL_H + 4, cellW)
            }
            pages.y += CELL_H + CAPTION_H
        }

        val notes = state.notes.filter { it.value.day == day }
        if (notes.isNotEmpty()) {
            pages.paragraph(context.getString(R.string.pdf_notes), bold)
            notes.forEach {
                val author = state.membersById[it.value.authorId]?.name.orEmpty()
                pages.paragraph("${it.value.text}\n— $author, ${Dates.time(it.value.createdAt)}", hand, fill = SUN)
            }
        }
        val places = state.places.filter { it.value.day == day }
        if (places.isNotEmpty()) {
            pages.paragraph(context.getString(R.string.pdf_places), bold)
            places.forEach {
                val comment = it.value.comment?.let { text -> " — $text" }.orEmpty()
                pages.paragraph("${Dates.time(it.value.visitedAt)}  ${it.value.name}$comment", body)
            }
        }
    }

    private fun accounts(pages: Pages, state: TripState) {
        if (state.expenses.isEmpty() && state.pending.isEmpty()) return
        val base = state.trip.value.baseCurrency
        fun name(id: String) = state.membersById[id]?.name ?: context.getString(R.string.someone)
        pages.newPage()
        pages.paragraph(context.getString(R.string.pdf_expenses), heading, gap = 20)
        state.expenses.forEach {
            val expense = it.value
            val original = if (expense.currency != base) " (${Money.format(expense.amountMinor, expense.currency)})" else ""
            pages.paragraph(
                "${Dates.short(expense.day)} · ${expense.title} · ${name(expense.payerId)} · " +
                    (
                        Ledger.baseAmount(expense, base)?.let { Money.format(it, base) }
                            ?: context.getString(R.string.amount_unconvertible)
                        ) + original,
                body,
            )
        }
        pages.paragraph(context.getString(R.string.pdf_total, Money.format(state.totals.totalMinor, base)), heading)
        pages.paragraph(context.getString(R.string.by_person), bold)
        (state.members.map { it.id } + state.totals.consumedByMember.keys.sorted()).distinct().forEach { id ->
            val consumed = state.totals.consumedByMember[id] ?: 0L
            if (id in state.membersById || consumed != 0L) {
                pages.paragraph("${name(id)}: ${Money.format(consumed, base)}", body)
            }
        }
        pages.paragraph(context.getString(R.string.pdf_settlement), bold)
        if (state.totals.transfers.isEmpty()) pages.paragraph(context.getString(R.string.settle_nothing), body)
        state.totals.transfers.forEach {
            pages.paragraph(
                context.getString(R.string.pdf_transfer, name(it.fromId), name(it.toId), Money.format(it.amountMinor, base)),
                body,
            )
        }
        if (state.pending.isNotEmpty()) {
            pages.paragraph(context.resources.getQuantityString(R.plurals.pdf_pending, state.pending.size, state.pending.size), body)
        }
    }

    private fun caption(canvas: Canvas, state: TripState, record: Record<Photo>, x: Float, y: Float, width: Float) {
        val author = state.membersById[record.value.authorId]?.name.orEmpty()
        val text = record.value.caption?.let { "$it · $author" } ?: author
        val layout = layout(text, hand, width.toInt(), lines = 1)
        canvas.withTranslation(x, y) { layout.draw(this) }
    }

    /** Fills [target] with the middle of the photo, decoding only as many pixels as needed. */
    private fun photo(canvas: Canvas, mediaId: String, target: RectF) {
        val image = ImageMath.decode(photoFile(mediaId), max(target.width(), target.height()).toInt())
        if (image == null) {
            canvas.drawRect(target, Paint().apply { color = SKY })
            return
        }
        val wanted = target.width() / target.height()
        val actual = image.width.toFloat() / image.height
        val source = if (actual > wanted) {
            val width = (image.height * wanted).toInt()
            Rect((image.width - width) / 2, 0, (image.width + width) / 2, image.height)
        } else {
            val height = (image.width / wanted).toInt()
            Rect(0, (image.height - height) / 2, image.width, (image.height + height) / 2)
        }
        canvas.drawBitmap(image, source, target, Paint(Paint.FILTER_BITMAP_FLAG))
        image.recycle()
    }

    private fun layout(text: String, paint: TextPaint, width: Int, lines: Int = Int.MAX_VALUE) =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(lines)
            .setEllipsize(android.text.TextUtils.TruncateAt.END.takeIf { lines != Int.MAX_VALUE })
            .build()

    /** The page being drawn, reused for all of them. */
    private inner class Pages(private val writer: PdfWriter) {
        private val bitmap = createBitmap(PAGE_W.toInt(), PAGE_H.toInt())
        val canvas = Canvas(bitmap)
        var y = MARGIN
        private var dirty = false

        init {
            canvas.drawColor(android.graphics.Color.WHITE)
        }

        fun ensure(height: Float) {
            if (y + height > PAGE_H - MARGIN) newPage()
            dirty = true
        }

        fun ensure(height: Int) = ensure(height.toFloat())

        fun newPage() {
            if (dirty) flush()
            y = MARGIN
        }

        fun paragraph(text: String, paint: TextPaint, gap: Int = 12, fill: Int? = null) {
            val inset = if (fill != null) 18f else 0f
            val width = (PAGE_W - 2 * MARGIN - 2 * inset).toInt()
            val all = layout(text, paint, width)
            // A text longer than a page is cut into pieces line by line.
            val room = PAGE_H - 2 * MARGIN - 2 * inset
            var first = 0
            while (first < all.lineCount) {
                var last = first
                while (last + 1 < all.lineCount && all.getLineBottom(last + 1) - all.getLineTop(first) <= room) last++
                val start = all.getLineStart(first)
                val end = all.getLineEnd(last)
                val piece = layout(text.substring(start, end).trimEnd(), paint, width)
                ensure(piece.height + 2 * inset)
                if (fill != null) {
                    canvas.drawRect(
                        MARGIN, y, PAGE_W - MARGIN, y + piece.height + 2 * inset,
                        Paint().apply { color = fill },
                    )
                }
                canvas.withTranslation(MARGIN + inset, y + inset) { piece.draw(this) }
                y += piece.height + 2 * inset + gap
                first = last + 1
            }
        }

        private fun flush() {
            val jpeg = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpeg)) throw IOException("Cannot encode page")
            writer.addPage(jpeg.toByteArray(), bitmap.width, bitmap.height)
            canvas.drawColor(android.graphics.Color.WHITE)
            dirty = false
        }

        fun finish() {
            if (dirty) flush()
            writer.close()
        }

        fun release() = bitmap.recycle()
    }

    private companion object {
        /** A4 at 150 dots per inch. */
        const val PAGE_W = 1240f
        const val PAGE_H = 1754f
        const val MARGIN = 80f
        const val GAP = 24f
        const val CELL_H = 400f
        const val CAPTION_H = 62f
        const val JPEG_QUALITY = 85
        const val INK = 0xFF16302B.toInt()
        const val TEAL = 0xFF0B5D53.toInt()
        const val SUN = 0xFFF4D35E.toInt()
        const val SKY = 0xFFCDE5F0.toInt()
    }
}
