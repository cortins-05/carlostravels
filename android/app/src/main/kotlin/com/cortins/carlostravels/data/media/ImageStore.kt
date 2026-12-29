package com.cortins.carlostravels.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.OriginalFile
import com.cortins.carlostravels.domain.isRealPosition
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Capture data read from the original file before it is downscaled. */
data class CaptureInfo(
    val takenAt: Long? = null,
    /** Calendar day in the time zone of the camera. */
    val day: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
)

data class ImportedImage(
    val mediaId: String,
    val width: Int,
    val height: Int,
    val info: CaptureInfo,
    /** Null for tickets, which only keep the reduced version. */
    val original: OriginalFile? = null,
)

object ImageMath {
    /** Largest power of two that keeps the longest side at or above [target]. */
    fun sampleSize(width: Int, height: Int, target: Int): Int {
        var sample = 1
        while (max(width, height) / (sample * 2) >= target) sample *= 2
        return sample
    }

    /** Size that fits in [maxSide] keeping the proportions; never enlarges. */
    fun fit(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
        val longest = max(width, height)
        if (longest <= maxSide) return width to height
        val scale = maxSide.toDouble() / longest
        return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
    }

    /** Decodes a file no larger than needed for [maxSide]; null when it is not an image. */
    fun decode(file: File, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        }
        return try {
            BitmapFactory.decodeFile(file.path, options)
        } catch (_: OutOfMemoryError) {
            // A picture too large for this phone right now is a picture that cannot be shown,
            // not a reason to close the app.
            null
        }
    }
}

/**
 * Photos and tickets in private storage: a reduced JPEG (at most 2560 px) with a thumbnail and,
 * for photos, the untouched original. Originals are never deleted by the app: nothing has been
 * uploaded yet.
 */
class ImageStore(
    private val context: Context,
    /** Room that must stay free after copying, so that a full disk never leaves half a photo. */
    private val spareBytes: Long = SPARE_BYTES,
    private val usableSpace: () -> Long = { context.filesDir.usableSpace },
) {
    private val mediaDir = File(context.filesDir, "media")
    private val thumbDir = File(context.filesDir, "thumbs")
    private val originalDir = File(context.filesDir, "originals")

    fun file(mediaId: String) = File(mediaDir, "${safe(mediaId)}.jpg")

    /** The thumbnail, or the full image when it arrived from another phone without one. */
    fun thumbnail(mediaId: String): File =
        File(thumbDir, "${safe(mediaId)}.jpg").takeIf { it.exists() } ?: file(mediaId)

    fun originalFile(mediaId: String, ext: String) = File(originalDir, "${safe(mediaId)}.${safe(ext)}")

    // Media ids come from synchronised data: never let one escape the folder.
    private fun safe(mediaId: String) = mediaId.filter { it.isLetterOrDigit() || it == '-' }

    /** Every copy of a picture whose trip is being taken off this phone. */
    fun delete(mediaId: String) {
        val id = safe(mediaId)
        file(mediaId).delete()
        File(thumbDir, "$id.jpg").delete()
        originalDir.listFiles { file -> file.name.substringBeforeLast('.') == id }?.forEach { it.delete() }
    }

    /** Removes copies interrupted by the process dying. */
    fun cleanUpPartial() {
        // Every file is written under this suffix and renamed when complete, so nothing an
        // entity refers to is ever touched.
        for (folder in listOf(originalDir, mediaDir, thumbDir)) {
            folder.listFiles { file -> file.name.endsWith(PART) }?.forEach { it.delete() }
        }
    }

    /**
     * Removes what an import left behind when the process died between writing the files and
     * recording the photo. A file goes only if its name is one of our identifiers, nothing in
     * [mentioned] has that identifier, and it has been there longer than any import lasts.
     * Returns how many files were removed.
     */
    fun removeUnrecorded(mentioned: Set<String>, now: Long = System.currentTimeMillis()): Int {
        var removed = 0
        for (folder in listOf(originalDir, mediaDir, thumbDir)) {
            for (file in folder.listFiles().orEmpty()) {
                val id = file.name.substringBeforeLast('.').lowercase()
                val age = now - file.lastModified()
                // A date in the future means the clock has moved: no way to tell how old it is.
                val abandoned = file.isFile && age > ORPHAN_AGE_MS && file.lastModified() > 0
                if (abandoned && ownId.matches(id) && id !in mentioned && file.delete()) removed++
            }
        }
        return removed
    }

    suspend fun import(uri: Uri, keepOriginal: Boolean): ImportedImage? = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri)
        import(mime, keepOriginal) {
            context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open $uri")
        }
    }

    /**
     * The source is read once, straight into a file, hashing while it streams. Either every file
     * is written or none: null means nothing was kept.
     */
    fun import(mime: String?, keepOriginal: Boolean, open: () -> InputStream): ImportedImage? {
        val mediaId = newId()
        val part = File(originalDir, "$mediaId$PART")
        val written = mutableListOf(part)
        var done = false
        try {
            originalDir.mkdirs()
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            open().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (usableSpace() < spareBytes + count) throw IOException("No space left")
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        bytes += count
                    }
                }
            }
            val exif = ExifInterface(part.path)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(part.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val decoded = ImageMath.decode(part, MAX_SIDE) ?: return null

            val reduced = file(mediaId)
            val thumb = File(thumbDir, "$mediaId.jpg")
            written += reduced
            written += thumb
            val (width, height) = save(decoded, exif, reduced, thumb)

            val original = if (keepOriginal) {
                val type = imageType(mime, bounds.outMimeType)
                val target = originalFile(mediaId, type.second)
                written += target
                if (!part.renameTo(target)) throw IOException("Cannot keep the original")
                OriginalFile(type.second, type.first, bytes, digest.digest().toHex())
            } else {
                null
            }
            done = true
            return ImportedImage(mediaId, width, height, captureInfo(exif), original)
        } catch (_: IOException) {
            return null
        } catch (_: SecurityException) {
            return null
        } catch (_: OutOfMemoryError) {
            // Too large to reduce on this phone right now: it counts as a photo that failed.
            return null
        } finally {
            if (!done) written.forEach { it.delete() } else part.delete()
        }
    }

    /** Only for files of an import that could not be recorded. */
    fun discard(image: ImportedImage) {
        file(image.mediaId).delete()
        File(thumbDir, "${image.mediaId}.jpg").delete()
        image.original?.let { originalFile(image.mediaId, it.ext).delete() }
    }

    private fun save(decoded: Bitmap, exif: ExifInterface, reduced: File, thumbnail: File): Pair<Int, Int> {
        val (width, height) = ImageMath.fit(decoded.width, decoded.height, MAX_SIDE)
        val matrix = Matrix()
        matrix.postScale(width.toFloat() / decoded.width, height.toFloat() / decoded.height)
        if (exif.isFlipped) matrix.postScale(-1f, 1f)
        matrix.postRotate(exif.rotationDegrees.toFloat())
        val turned = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (turned !== decoded) decoded.recycle()
        val full = onWhite(turned)
        try {
            write(full, reduced, JPEG_QUALITY)
            val (thumbWidth, thumbHeight) = ImageMath.fit(full.width, full.height, THUMB_SIDE)
            val thumb = full.scale(thumbWidth, thumbHeight)
            write(thumb, thumbnail, THUMB_QUALITY)
            if (thumb !== full) thumb.recycle()
            return full.width to full.height
        } finally {
            full.recycle()
        }
    }

    /** JPEG has no transparency and would paint it black: a PNG or GIF goes on white paper. */
    private fun onWhite(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        val flat = createBitmap(bitmap.width, bitmap.height)
        Canvas(flat).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        bitmap.recycle()
        return flat
    }

    private fun write(bitmap: Bitmap, target: File, quality: Int) {
        target.parentFile?.mkdirs()
        val part = File(target.path + PART)
        try {
            val written = part.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }
            if (!written || !part.renameTo(target)) throw IOException("Cannot write ${target.name}")
        } finally {
            part.delete()
        }
    }

    companion object {
        const val MAX_SIDE = 2560
        private const val THUMB_SIDE = 480
        private const val JPEG_QUALITY = 85
        private const val THUMB_QUALITY = 80
        private const val SPARE_BYTES = 50L * 1024 * 1024
        private const val PART = ".part"
        private const val ORPHAN_AGE_MS = 24L * 60 * 60 * 1000
        private val ownId = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        private val exifDate = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")

        private val extensions = mapOf(
            "image/jpeg" to "jpg", "image/heic" to "heic", "image/heif" to "heif", "image/png" to "png",
            "image/webp" to "webp", "image/gif" to "gif", "image/avif" to "avif",
            "image/x-adobe-dng" to "dng",
        )

        /** (mime, extension), trusting the provider first and the file contents second. */
        fun imageType(declared: String?, decoded: String?): Pair<String, String> {
            val mime = listOfNotNull(declared, decoded).firstOrNull { it in extensions }
                ?: declared ?: decoded ?: "application/octet-stream"
            return mime to (extensions[mime] ?: "bin")
        }

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().toHex()
        }

        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

        fun captureInfo(exif: ExifInterface, zone: ZoneId = ZoneId.systemDefault()): CaptureInfo {
            val local = (
                exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                )?.let {
                try {
                    // A camera with its clock reset says 1970: that is no date at all.
                    LocalDateTime.parse(it.trim(), exifDate).takeIf { date -> date.year > 1970 }
                } catch (_: DateTimeException) {
                    null
                }
            }
            val offset = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)?.let {
                try {
                    ZoneOffset.of(it.trim())
                } catch (_: DateTimeException) {
                    null
                }
            }
            // Redacted locations come back missing or as 0,0; broken ones out of range or not a number.
            val position = exif.latLong?.takeIf { isRealPosition(it[0], it[1]) }
            return CaptureInfo(
                takenAt = local?.atZone(offset ?: zone)?.toInstant()?.toEpochMilli(),
                day = local?.toLocalDate()?.toString(),
                lat = position?.get(0),
                lng = position?.get(1),
            )
        }
    }
}
