package com.cortins.carlostravels.receipts

import android.graphics.Bitmap
import com.cortins.carlostravels.data.media.ImageMath
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.ModelLinesParser
import com.cortins.carlostravels.domain.NEW_PREFIX
import com.cortins.carlostravels.domain.ReceiptItem
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Candidate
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
class GeminiReceiptReader(
    /** What the recognisers see on the ticket, to help the model and to check it. */
    private val texts: suspend (File) -> List<String>,
) : AiReceiptReader, TicketModel {
    private val model by lazy { Generation.getClient() }
    private val oneAtATime = Mutex()
    private val reading = TicketReading(this, texts)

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
    override fun download(): Flow<ModelDownload> = flow {
        var total: Long? = null
        model.download().collect { status ->
            when (status) {
                is DownloadStatus.DownloadStarted -> {
                    total = status.bytesToDownload
                    emit(ModelDownload(0, total))
                }
                is DownloadStatus.DownloadProgress -> emit(ModelDownload(status.totalBytesDownloaded, total))
                is DownloadStatus.DownloadFailed -> throw status.e
                else -> Unit
            }
        }
    }

    override suspend fun read(image: File, baseCurrency: String, categories: CategorySet): ReadResult = oneAtATime.withLock {
        withContext(Dispatchers.Default) {
            try {
                reading.read(image, baseCurrency, categories)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                ReadResult.Failed(note = ReadingNote(ReadingNote.Kind.BASIC, e.javaClass.simpleName))
            }
        }
    }

    override suspend fun ask(image: File?, prompt: String, maxTokens: Int): ModelAnswer {
        val bitmap = image?.let { ImageMath.decode(it, MODEL_SIDE) ?: throw ModelFailure("foto ilegible") }
        try {
            val request = if (bitmap != null) {
                generateContentRequest(ImagePart(bitmap), TextPart(prompt)) {
                    temperature = 0f
                    topK = 1
                    candidateCount = 1
                    maxOutputTokens = maxTokens
                }
            } else {
                generateContentRequest(TextPart(prompt)) {
                    temperature = 0f
                    topK = 1
                    candidateCount = 1
                    maxOutputTokens = maxTokens
                }
            }
            val candidate = model.generateContent(request).candidates.firstOrNull()
            return ModelAnswer(candidate?.text.orEmpty(), candidate?.finishReason == Candidate.FinishReason.MAX_TOKENS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: GenAiException) {
            currentCoroutineContext().ensureActive()
            throw ModelFailure(nameOf(e.errorCode), later = e.errorCode in retryLater)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            throw ModelFailure(e.javaClass.simpleName)
        } finally {
            bitmap?.recycle()
        }
    }

    /** The name of an error code, which says nothing about the ticket. */
    private fun nameOf(code: Int): String = GenAiException.ErrorCode::class.java.declaredFields
        .firstOrNull { it.type == Int::class.javaPrimitiveType && runCatching { it.getInt(null) }.getOrNull() == code }
        ?.name ?: "error $code"

    override suspend fun readItems(image: File, currency: String, categories: CategorySet): List<ReceiptItem> = oneAtATime.withLock {
        withContext(Dispatchers.Default) {
            val text = texts(image).joinToString("\n")
            val bitmap = ImageMath.decode(image, MODEL_SIDE) ?: return@withContext emptyList()
            try {
                // Some model versions allow less room than others: a shorter list beats none.
                askLines(bitmap, currency, text, categories, LINES_TOKENS)
                    ?: askLines(bitmap, currency, text, categories, SHORT_TOKENS).orEmpty()
            } finally {
                bitmap.recycle()
            }
        }
    }

    /** Null when the request itself failed. */
    private suspend fun askLines(
        bitmap: Bitmap,
        currency: String,
        text: String,
        categories: CategorySet,
        tokens: Int,
    ): List<ReceiptItem>? = try {
        val request = generateContentRequest(ImagePart(bitmap), TextPart(linesPrompt(currency, categories))) {
            temperature = 0f
            topK = 1
            candidateCount = 1
            maxOutputTokens = tokens
        }
        val candidate = model.generateContent(request).candidates.firstOrNull()
        ModelLinesParser.parse(
            candidate?.text.orEmpty(), currency, text,
            truncated = candidate?.finishReason == Candidate.FinishReason.MAX_TOKENS,
            categories = categories, newId = ::newId,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    private fun names(categories: CategorySet) = categories.active.joinToString { categories[it].name }

    private fun linesPrompt(currency: String, categories: CategorySet) = """
        This is a photo of a receipt in $currency, in any language; RMB and yuan mean CNY. A card
        payment slip has no purchases: then answer nothing. List what was bought, one purchase
        per line of text and nothing else, as
        name|quantity|amount|category
        name is written as on the receipt. amount is the price of the whole line, with a dot for
        decimals; discounts are negative. category is one of: ${names(categories)}.
        Only if none of them fits, write ${NEW_PREFIX} and a short new name in Spanish instead.
        Do not list the total, subtotals, taxes, payment or change. Skip what you cannot read.
        Never guess and never make up a line.
    """.trimIndent()

    private companion object {
        const val LINES_TOKENS = 1024
        const val SHORT_TOKENS = 256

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

    }
}
