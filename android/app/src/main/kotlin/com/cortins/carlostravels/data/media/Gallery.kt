package com.cortins.carlostravels.data.media

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Copies a file, byte for byte, into the phone's gallery. */
class Gallery(private val context: Context) {
    suspend fun save(source: File, name: String, mime: String): Boolean = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Carlos Travels")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        var saved = false
        val uri = try {
            resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
        } catch (_: IllegalArgumentException) {
            null
        } ?: return@withContext false
        try {
            resolver.openOutputStream(uri)?.use { output ->
                source.inputStream().use { it.copyTo(output) }
                saved = true
            }
            if (saved) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
        } catch (_: IOException) {
            saved = false
        } finally {
            if (!saved) resolver.delete(uri, null, null)
        }
        saved
    }
}
