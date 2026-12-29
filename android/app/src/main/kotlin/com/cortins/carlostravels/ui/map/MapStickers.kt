package com.cortins.carlostravels.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.media.ImageMath
import java.io.File

/** The images the map paints: the same in both themes, as a sticker does not change at night. */
internal object MapStickers {
    private const val WHITE = android.graphics.Color.WHITE
    private const val BERRY = 0xFFB01E52.toInt()
    private const val TEAL = 0xFF0B5D53.toInt()
    private const val SUN = 0xFFF4D35E.toInt()
    private const val INK = 0xFF16302B.toInt()
    private const val SHADOW = 0x5916302B

    /**
     * A round photo with a white rim and the day number in a raspberry badge. With [more] stops on
     * the same sticker it sits on a small pile and says how many are underneath.
     */
    fun sticker(context: Context, day: Int, more: Int, photo: File?, density: Float): Bitmap {
        val size = (68 * density).toInt()
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val centre = size / 2f
        val radius = 26 * density
        fun paper(dx: Float) {
            paint.color = WHITE
            paint.setShadowLayer(5 * density, 0f, 2 * density, SHADOW)
            canvas.drawCircle(centre + dx, centre - dx, radius, paint)
            paint.clearShadowLayer()
        }
        if (more > 1) paper(6 * density)
        if (more > 0) paper(3 * density)
        paper(0f)

        val inner = radius - 3 * density
        val image = photo?.let { ImageMath.decode(it, (radius * 4).toInt()) }
        if (image != null) {
            val shader = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val scale = inner * 2 / minOf(image.width, image.height)
            shader.setLocalMatrix(
                Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(centre - image.width * scale / 2, centre - image.height * scale / 2)
                },
            )
            paint.shader = shader
        } else {
            paint.color = TEAL
        }
        canvas.drawCircle(centre, centre, inner, paint)
        paint.shader = null

        paint.typeface = context.resources.getFont(R.font.nunito_sans) ?: Typeface.DEFAULT_BOLD
        paint.fontVariationSettings = "'wght' 800"
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 13 * density
        fun text(value: String, x: Float, y: Float, color: Int) {
            paint.color = color
            canvas.drawText(value, x, y - (paint.ascent() + paint.descent()) / 2, paint)
        }
        val badge = 11 * density
        val corner = centre + 19 * density
        paint.color = BERRY
        canvas.drawCircle(corner, corner, badge, paint)
        text(day.toString(), corner, corner, WHITE)

        if (more > 0) {
            val label = if (more > 99) "99+" else "+$more"
            val half = maxOf(badge, paint.measureText(label) / 2 + 5 * density)
            val x = size - half - density
            val y = badge + density
            paint.color = SUN
            canvas.drawRoundRect(RectF(x - half, y - badge, x + half, y + badge), badge, badge, paint)
            text(label, x, y, INK)
        }
        return bitmap
    }

    /** The point being chosen in the picker. */
    fun marker(density: Float): Bitmap {
        val size = (28 * density).toInt()
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = WHITE
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.color = BERRY
        canvas.drawCircle(size / 2f, size / 2f, size / 2f - 4 * density, paint)
        return bitmap
    }
}
