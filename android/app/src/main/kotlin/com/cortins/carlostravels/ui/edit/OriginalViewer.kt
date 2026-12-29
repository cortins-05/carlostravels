package com.cortins.carlostravels.ui.edit

import android.graphics.ImageDecoder
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.cortins.carlostravels.R
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.IconAction
import com.cortins.carlostravels.ui.theme.DarkBackdrop
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import java.io.File
import java.io.IOException
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The most pixels a single bitmap can have and still be drawn (4 bytes each, under 100 MB). */
private const val PIXEL_BUDGET = 24_500_000.0

private sealed interface Decoded {
    data object Loading : Decoded
    data object Failed : Decoded
    data class Ready(val image: androidx.compose.ui.graphics.ImageBitmap, val reduced: Boolean) : Decoded
}

/** The untouched original, decoded at its own size when it fits in one bitmap, with pinch zoom. */
@Composable
fun OriginalViewer(file: File, pixelBudget: Double = PIXEL_BUDGET, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    DarkBackdrop(navigation = true)
    val colors = Theme.colors
    val decoded by produceState<Decoded>(Decoded.Loading, file.path) {
        value = withContext(Dispatchers.IO) {
            try {
                var reduced = false
                val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val pixels = info.size.width.toDouble() * info.size.height
                    if (pixels > pixelBudget) {
                        reduced = true
                        val scale = sqrt(pixelBudget / pixels)
                        decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
                    }
                }
                Decoded.Ready(bitmap.asImageBitmap(), reduced)
            } catch (_: IOException) {
                Decoded.Failed
            } catch (_: OutOfMemoryError) {
                Decoded.Failed
            }
        }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().background(colors.viewer).windowInsetsPadding(WindowInsets.safeDrawing)) {
        when (val current = decoded) {
            Decoded.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = colors.onViewer)
            Decoded.Failed -> Text(
                stringResource(R.string.original_unreadable),
                style = Type.bold, color = colors.onViewer, modifier = Modifier.align(Alignment.Center),
            )
            is Decoded.Ready -> Image(
                current.image,
                stringResource(R.string.view_original),
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 10f)
                            val limit = Offset(size.width * (scale - 1) / 2, size.height * (scale - 1) / 2)
                            val moved = offset + pan
                            offset = Offset(moved.x.coerceIn(-limit.x, limit.x), moved.y.coerceIn(-limit.y, limit.y))
                        }
                    }
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                contentScale = ContentScale.Fit,
            )
        }
        if ((decoded as? Decoded.Ready)?.reduced == true) {
            Text(
                stringResource(R.string.original_scaled_down),
                style = Type.small, color = colors.onViewer,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(colors.viewer.copy(alpha = 0.7f)).padding(12.dp),
            )
        }
        IconAction(AppIcons.Close, stringResource(R.string.close), onClose, colors.onViewer)
    }
}
