package com.cortins.carlostravels.receipts

import android.graphics.Bitmap
import com.cortins.carlostravels.data.media.ImageMath
import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.OcrReceiptParser
import com.cortins.carlostravels.domain.ReceiptProposal
import com.cortins.carlostravels.domain.completed
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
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
    private val latin by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val chinese by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }

    override suspend fun read(image: File, baseCurrency: String, categories: CategorySet): ReadResult = withContext(Dispatchers.Default) {
        val texts = texts(image)
        val found = texts.map { OcrReceiptParser.parse(it, baseCurrency) }
            .reduceOrNull { first, second -> completed(first, second, baseCurrency) ?: ReceiptProposal() }
        if (found == null) ReadResult.Failed() else ReadResult.Read(found)
    }

    /**
     * What each recogniser sees, the one that knows the writing of the ticket first. Both are kept:
     * nothing the Latin one reads is lost. Empty when nothing can be recognised.
     */
    suspend fun texts(image: File): List<String> = withContext(Dispatchers.Default) {
        val bitmap = ImageMath.decode(image, OCR_SIDE) ?: return@withContext emptyList()
        // The bitmap is not recycled: a recogniser may still hold it after a cancellation.
        val read = listOfNotNull(recognise(latin, bitmap), recognise(chinese, bitmap)).filter { it.isNotBlank() }
        read.sortedByDescending { text -> text.count { it in '\u4e00'..'\u9fff' || it in '\u3040'..'\u30ff' } }
    }

    /** Everything written on the ticket, or null when it cannot be recognised. */
    suspend fun text(image: File): String? = texts(image).takeIf { it.isNotEmpty() }?.joinToString("\n")

    private suspend fun recognise(recognizer: TextRecognizer, bitmap: Bitmap): String? =
        suspendCancellableCoroutine { continuation ->
            try {
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { continuation.resume(it.text) }
                    .addOnFailureListener { continuation.resume(null) }
                    .addOnCanceledListener { continuation.resume(null) }
            } catch (_: Exception) {
                continuation.resume(null)
            }
        }

    private companion object {
        const val OCR_SIDE = 2560
    }
}
