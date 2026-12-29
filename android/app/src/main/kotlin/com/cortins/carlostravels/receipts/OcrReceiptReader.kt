package com.cortins.carlostravels.receipts

import com.cortins.carlostravels.data.media.ImageMath
import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.OcrReceiptParser
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * On-device text recognition plus parsing rules. Only a starting point for filling a ticket by
 * hand: it is deliberately not an [AiReceiptReader], so it can never publish a reading.
 */
class OcrReceiptReader : ReceiptReader {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    override suspend fun read(image: File, baseCurrency: String, categories: CategorySet): ReadResult = withContext(Dispatchers.Default) {
        val text = text(image)
        if (text == null) ReadResult.Failed() else ReadResult.Read(OcrReceiptParser.parse(text, baseCurrency))
    }

    /** Everything written on the ticket, or null when it cannot be recognised. */
    suspend fun text(image: File): String? = withContext(Dispatchers.Default) {
        val bitmap = ImageMath.decode(image, OCR_SIDE) ?: return@withContext null
        suspendCancellableCoroutine { continuation ->
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { continuation.resume(it.text) }
                .addOnFailureListener { continuation.resume(null) }
                .addOnCanceledListener { continuation.resume(null) }
        }
        // The bitmap is not recycled: the recogniser may still hold it after a cancellation.
    }

    private companion object {
        const val OCR_SIDE = 2560
    }
}
