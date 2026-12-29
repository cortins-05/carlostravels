package com.cortins.carlostravels.ui.components

import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.cortins.carlostravels.data.media.ImageMath
import com.cortins.carlostravels.ui.theme.Theme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where screens get their pictures from. */
interface MediaSource {
    fun thumbnail(mediaId: String): File
    fun full(mediaId: String): File

    /** An image already in memory, shown without waiting. */
    fun cached(file: File, maxSide: Int): ImageBitmap?

    suspend fun load(file: File, maxSide: Int): ImageBitmap?
}

class CachingMediaSource(
    private val thumbnailFile: (String) -> File,
    private val fullFile: (String) -> File,
) : MediaSource {
    private val cache = object : LruCache<String, android.graphics.Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).toInt(),
    ) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.allocationByteCount
    }

    override fun thumbnail(mediaId: String) = thumbnailFile(mediaId)
    override fun full(mediaId: String) = fullFile(mediaId)

    override fun cached(file: File, maxSide: Int): ImageBitmap? = cache.get("$maxSide:${file.path}")?.asImageBitmap()

    override suspend fun load(file: File, maxSide: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        ImageMath.decode(file, maxSide)?.also { cache.put("$maxSide:${file.path}", it) }?.asImageBitmap()
    }
}

val LocalMedia = staticCompositionLocalOf<MediaSource> { error("No MediaSource provided") }

/** A stored photo or ticket, decoded off the main thread. */
@Composable
fun MediaImage(
    mediaId: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    full: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val source = LocalMedia.current
    val file = if (full) source.full(mediaId) else source.thumbnail(mediaId)
    val maxSide = if (full) 1600 else 480
    val bitmap by produceState(source.cached(file, maxSide), file.path, maxSide) {
        if (value == null) value = source.load(file, maxSide)
    }
    val image = bitmap
    if (image != null) {
        Image(image, contentDescription, modifier, Alignment.Center, contentScale)
    } else {
        // Loading, or a photo that has not arrived from another phone yet.
        Box(
            modifier.background(Theme.colors.sky)
                .then(
                    if (contentDescription != null) {
                        Modifier.semantics { this.contentDescription = contentDescription }
                    } else {
                        Modifier
                    },
                ),
        )
    }
}
