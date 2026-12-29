package com.cortins.carlostravels.receipts

import android.graphics.Bitmap
import com.cortins.carlostravels.data.media.ImageMath
import com.cortins.carlostravels.data.newId
import com.cortins.carlostravels.domain.CategorySet
import com.cortins.carlostravels.domain.ModelAnswerParser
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
    /** The text of the ticket, to check the amounts of the lines against. */
    private val ticketText: suspend (File) -> String,
) : AiReceiptReader {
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

    override suspend fun read(image: File, baseCurrency: String, categories: CategorySet): ReadResult = oneAtATime.withLock {
        withContext(Dispatchers.Default) {
            val bitmap = ImageMath.decode(image, MODEL_SIDE) ?: return@withContext ReadResult.Failed()
            try {
                val request = generateContentRequest(ImagePart(bitmap), TextPart(prompt(categories))) {
                    temperature = 0f
                    topK = 1
                    candidateCount = 1
                    maxOutputTokens = 256
                }
                val answer = model.generateContent(request).candidates.firstOrNull()?.text.orEmpty()
                val proposal = ModelAnswerParser.parse(answer, baseCurrency, categories)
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

    override suspend fun readItems(image: File, currency: String, categories: CategorySet): List<ReceiptItem> = oneAtATime.withLock {
        withContext(Dispatchers.Default) {
            val text = ticketText(image)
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
        This is a photo of a shop or restaurant receipt in $currency. List what was bought, one
        purchase per line of text and nothing else, as
        name|quantity|amount|category
        name is written as on the receipt. amount is the price of the whole line, with a dot for
        decimals; discounts are negative. category is one of: ${names(categories)}.
        Only if none of them fits, write ${NEW_PREFIX} and a short new name in Spanish instead.
        Do not list the total, subtotals, taxes, payment or change. Skip what you cannot read.
        Never guess and never make up a line.
    """.trimIndent()

    private fun prompt(categories: CategorySet) = """
        This is a photo of a shop or restaurant receipt. Answer with one JSON object and nothing else:
        {"merchant": string or null, "date": "YYYY-MM-DD" or null, "total": "1234.56" or null,
         "currency": ISO 4217 code or null, "category": one of ${names(categories)}, or null,
         "suggestedCategory": null, or a short new category name in Spanish only if none of those fits}
        "total" is the final amount paid, with a dot for decimals and no thousands separator.
        Use null for anything that you cannot read with certainty. Never guess.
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
