package com.cortins.carlostravels.receipts

import com.cortins.carlostravels.data.media.ImageMath
import com.cortins.carlostravels.domain.Category
import com.cortins.carlostravels.domain.ModelAnswerParser
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Gemini Nano on the phone, through the ML Kit Prompt API with image input. */
class GeminiReceiptReader : AiReceiptReader {
    private val model by lazy { Generation.getClient() }
    private val oneAtATime = Mutex()

    override suspend fun status(): ModelStatus = try {
        when (model.checkStatus()) {
            FeatureStatus.AVAILABLE -> ModelStatus.AVAILABLE
            FeatureStatus.DOWNLOADABLE -> ModelStatus.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> ModelStatus.DOWNLOADING
            else -> ModelStatus.UNAVAILABLE
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Phones without AICore fail instead of answering UNAVAILABLE.
        ModelStatus.UNAVAILABLE
    }

    override fun download(): Flow<Long> = flow {
        model.download().collect { status ->
            when (status) {
                is DownloadStatus.DownloadProgress -> emit(status.totalBytesDownloaded)
                is DownloadStatus.DownloadFailed -> throw status.e
                else -> Unit
            }
        }
    }

    override suspend fun read(image: File, baseCurrency: String): ReadResult = oneAtATime.withLock {
        withContext(Dispatchers.Default) {
            val bitmap = ImageMath.decode(image, MODEL_SIDE) ?: return@withContext ReadResult.Failed()
            try {
                val request = generateContentRequest(ImagePart(bitmap), TextPart(PROMPT)) {
                    temperature = 0f
                    topK = 1
                    candidateCount = 1
                    maxOutputTokens = 256
                }
                val answer = model.generateContent(request).candidates.firstOrNull()?.text.orEmpty()
                val proposal = ModelAnswerParser.parse(answer, baseCurrency)
                if (proposal?.ok == true) ReadResult.Read(proposal) else ReadResult.Failed(proposal)
            } catch (e: CancellationException) {
                throw e
            } catch (e: GenAiException) {
                currentCoroutineContext().ensureActive()
                if (e.errorCode in retryLater) ReadResult.Deferred else ReadResult.Failed()
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                ReadResult.Failed()
            } finally {
                bitmap.recycle()
            }
        }
    }

    private companion object {
        const val MODEL_SIDE = 1536

        val retryLater = setOf(
            GenAiException.ErrorCode.BUSY,
            GenAiException.ErrorCode.CANCELLED,
            GenAiException.ErrorCode.NOT_AVAILABLE,
            GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED,
            GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED,
            GenAiException.ErrorCode.NOT_ENOUGH_DISK_SPACE,
            GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE,
        )

        val PROMPT = """
            This is a photo of a shop or restaurant receipt. Answer with one JSON object and nothing else:
            {"merchant": string or null, "date": "YYYY-MM-DD" or null, "total": "1234.56" or null,
             "currency": ISO 4217 code or null, "category": one of ${Category.all.joinToString()} or null}
            "total" is the final amount paid, with a dot for decimals and no thousands separator.
            Use null for anything that you cannot read with certainty. Never guess.
        """.trimIndent()
    }
}
