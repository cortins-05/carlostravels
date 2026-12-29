package com.cortins.carlostravels.ui.edit

import android.content.ActivityNotFoundException
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.TakePicture
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.photopicker.activity.PickMultipleVisualMedia
import androidx.photopicker.activity.PickVisualMedia
import androidx.photopicker.activity.PickVisualMediaRequest
import com.cortins.carlostravels.R
import com.cortins.carlostravels.domain.Photo
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.ui.components.AppIcons
import com.cortins.carlostravels.ui.components.MediaImage
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.theme.Theme
import com.cortins.carlostravels.ui.theme.Type
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Photos chosen in a form that is not saved yet: addresses from the gallery and files from the camera. */
data class PickedPhotos(val gallery: List<String> = emptyList(), val shots: List<String> = emptyList()) {
    val size get() = gallery.size + shots.size
    val isEmpty get() = size == 0

    companion object {
        val saver = listSaver<PickedPhotos, List<String>>({ listOf(it.gallery, it.shots) }, { PickedPhotos(it[0], it[1]) })
    }
}

private const val THUMBNAIL = 240

/** The optional photos of a place: those it has and those about to be added. */
@Composable
fun PlacePhotos(
    existing: List<Photo>,
    added: PickedPhotos,
    keepShot: (File) -> String,
    dropShots: (List<String>) -> Unit,
    onChange: (PickedPhotos) -> Unit,
) {
    val context = LocalContext.current
    var shotPath by rememberSaveable { mutableStateOf<String?>(null) }
    var noCamera by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { uris ->
        onChange(added.copy(gallery = (added.gallery + uris.map(Uri::toString)).distinct()))
    }
    val camera = rememberLauncherForActivityResult(TakePicture()) { taken ->
        val shot = shotPath?.let(::File)
        shotPath = null
        if (shot != null && taken && shot.length() > 0) onChange(added.copy(shots = added.shots + keepShot(shot))) else shot?.delete()
    }

    Text(stringResource(R.string.place_photos), style = Type.bold)
    if (existing.isNotEmpty() || !added.isEmpty) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            existing.forEach { photo ->
                val description = photo.caption ?: stringResource(R.string.place_photo)
                Print { MediaImage(photo.mediaId, description, Modifier.fillMaxSize()) }
            }
            added.gallery.forEach { uri ->
                Print({ onChange(added.copy(gallery = added.gallery - uri)) }) { PickedImage(uri, null) }
            }
            added.shots.forEach { path ->
                Print({ dropShots(listOf(path)); onChange(added.copy(shots = added.shots - path)) }) { PickedImage(null, path) }
            }
        }
    }
    if (!added.isEmpty) {
        Text(
            pluralStringResource(R.plurals.photos_to_add, added.size, added.size),
            style = Type.small, color = Theme.colors.muted,
        )
    }
    SecondaryButton(
        stringResource(R.string.place_add_photos),
        {
            picker.launch(
                PickVisualMediaRequest.Builder().setMediaType(PickVisualMedia.ImageOnly)
                    .setLocationMetadataAccessRequested(true).build(),
            )
        },
    )
    SecondaryButton(
        stringResource(R.string.place_take_photo),
        {
            if (shotPath == null) {
                val shot = File(File(context.cacheDir, "camera").apply { mkdirs() }, "${newId()}.jpg")
                shotPath = shot.path
                try {
                    camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", shot))
                } catch (_: ActivityNotFoundException) {
                    shotPath = null
                    noCamera = true
                }
            }
        },
    )
    if (noCamera) Text(stringResource(R.string.no_camera), style = Type.small, color = Theme.colors.muted)
}

/** A small print with its white edge, like those of the diary. */
@Composable
private fun Print(onRemove: (() -> Unit)? = null, image: @Composable () -> Unit) {
    Box(Modifier.size(104.dp)) {
        Box(Modifier.fillMaxSize().background(Theme.colors.card).padding(6.dp)) { image() }
        if (onRemove != null) {
            Box(
                Modifier.align(Alignment.TopEnd).size(48.dp).clickable(role = Role.Button, onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    AppIcons.Close, stringResource(R.string.place_drop_photo),
                    Modifier.size(26.dp).background(Theme.colors.card).padding(4.dp), tint = Theme.colors.tealAccent,
                )
            }
        }
    }
}

/** Not in the app's storage yet, so it is read, small, from where it is. */
@Composable
private fun PickedImage(uri: String?, path: String?) {
    val resolver = LocalContext.current.contentResolver
    val description = stringResource(R.string.place_new_photo)
    val bitmap by produceState<ImageBitmap?>(null, uri, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val source = if (path != null) ImageDecoder.createSource(File(path)) else ImageDecoder.createSource(resolver, Uri.parse(uri))
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setTargetSampleSize((minOf(info.size.width, info.size.height) / THUMBNAIL).coerceAtLeast(1))
                }.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(Modifier.fillMaxSize().background(Theme.colors.dotted)) {
        bitmap?.let { Image(it, description, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
