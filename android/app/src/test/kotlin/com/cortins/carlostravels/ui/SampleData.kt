package com.cortins.carlostravels.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.cortins.carlostravels.data.media.ImageMath
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.Dates
import com.cortins.carlostravels.domain.Expense
import com.cortins.carlostravels.domain.Member
import com.cortins.carlostravels.domain.Note
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.domain.Place
import com.cortins.carlostravels.domain.Receipt
import com.cortins.carlostravels.domain.ReceiptReading
import com.cortins.carlostravels.domain.Record
import com.cortins.carlostravels.domain.Trip
import com.cortins.carlostravels.domain.TripState
import com.cortins.carlostravels.ui.components.MediaSource
import java.io.File

/** Invented trip used only by tests. */
object SampleData {
    private val people = listOf("ana" to "Ana", "marta" to "Marta", "luis" to "Luis", "pablo" to "Pablo")
    private val colors = listOf("#0B5D53", "#B01E52", "#2E6FA7", "#8A4FBF")

    private fun at(day: String, hour: Int) = Dates.onDay(day, 0) + hour * 3_600_000L

    private fun photo(id: String, day: String, hour: Int, lat: Double, lng: Double, author: String, caption: String?) =
        Record(id, "t", Photo(id, author, at(day, hour), day, lat, lng, width = 800, height = 600, caption = caption))

    private fun expense(id: String, day: String, title: String, cents: Long, payer: String, category: String) =
        Record(id, "t", Expense(payer, payer, title, cents, "EUR", "1", category, day, people.map { it.first }))

    val state = TripState(
        trip = Record("t", "t", Trip("Lisboa", "2026-10-09", "2026-10-12", "EUR")),
        members = people.mapIndexed { index, (id, name) -> Record(id, "t", Member(name, colors[index])) },
        photos = listOf(
            photo("alfama", "2026-10-09", 3, 38.7120, -9.1300, "ana", "Alfama desde arriba"),
            photo("tranvia", "2026-10-09", 6, 38.7100, -9.1400, "luis", "El 28"),
            photo("belem", "2026-10-10", 0, 38.6916, -9.2160, "marta", "Torre de Belém"),
            photo("pasteis", "2026-10-10", 2, 38.6975, -9.2030, "pablo", "Pasteles"),
            photo("sintra", "2026-10-11", 1, 38.7979, -9.3903, "ana", "Sintra"),
            photo("mar", "2026-10-11", 7, 38.6979, -9.4215, "luis", "Cascais"),
        ),
        notes = listOf(
            Record(
                "n1", "t",
                Note("marta", "Pedimos seis pasteles y volvimos a por otros seis.", at("2026-10-10", 3), "2026-10-10"),
            ),
        ),
        places = listOf(
            Record("p1", "t", Place("luis", "Mosteiro dos Jerónimos", 38.6979, -9.2065, at("2026-10-10", 1), "2026-10-10")),
        ),
        expenses = listOf(
            expense("e1", "2026-10-09", "Apartamento", 42000, "ana", Category.LODGING),
            expense("e2", "2026-10-09", "Cena en Alfama", 8640, "luis", Category.FOOD),
            expense("e3", "2026-10-10", "Entradas Torre", 2720, "marta", Category.ACTIVITIES),
            expense("e4", "2026-10-10", "Pasteles de Belém", 1560, "pablo", Category.FOOD),
            expense("e5", "2026-10-10", "Cena en el puerto", 7280, "marta", Category.FOOD),
            expense("e6", "2026-10-11", "Tren a Sintra", 1840, "pablo", Category.TRANSPORT),
        ),
        receipts = listOf(
            Record("r1", "t", Receipt("ticket1", "ana", at("2026-10-11", 8), "2026-10-11")),
            Record("r2", "t", Receipt("ticket2", "luis", at("2026-10-11", 9), "2026-10-11")),
        ),
        readings = listOf(
            Record(
                "rr", "t",
                ReceiptReading("r1", "pixel", 1, true, merchant = "Casa Piriquita", amountMinor = 2350, currency = "EUR"),
            ),
        ),
        myMemberId = "ana",
    )
}

/** Draws simple landscapes and serves them without background work, so screenshots are complete. */
class SampleMedia(context: Context) : MediaSource {
    private val folder = File(context.cacheDir, "samples").apply { mkdirs() }
    private val cache = mutableMapOf<String, ImageBitmap>()

    override fun thumbnail(mediaId: String): File = File(folder, "$mediaId.png").also { if (!it.exists()) draw(it, mediaId) }

    override fun full(mediaId: String) = thumbnail(mediaId)

    override fun cached(file: File, maxSide: Int) = cache.getOrPut(file.path) {
        ImageMath.decode(file, maxSide)!!.asImageBitmap()
    }

    override suspend fun load(file: File, maxSide: Int) = cached(file, maxSide)

    private fun draw(file: File, seed: String) {
        val hue = (seed.hashCode().mod(360)).toFloat()
        val bitmap = Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, 0f, 360f,
            android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.35f, 0.95f)),
            android.graphics.Color.HSVToColor(floatArrayOf((hue + 40) % 360, 0.45f, 0.75f)),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, 480f, 360f, paint)
        paint.shader = null
        paint.color = android.graphics.Color.HSVToColor(floatArrayOf((hue + 180) % 360, 0.5f, 0.45f))
        canvas.drawCircle(120f, 420f, 200f, paint)
        canvas.drawCircle(380f, 450f, 220f, paint)
        paint.color = 0xFFFFF3C4.toInt()
        canvas.drawCircle(360f, 80f, 36f, paint)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
