package com.cortins.carlostravels.receipts

import java.io.File

/** What the model answered; [truncated] when it ran out of room. */
data class ModelAnswer(val text: String, val truncated: Boolean = false)

/**
 * A request the model did not answer. [code] is a short technical name, safe to show and to log;
 * [later] when trying again another time may work.
 */
class ModelFailure(val code: String, val later: Boolean = false) : Exception(code)

/** The model, with nothing about tickets in it, so that the reading can be tested without one. */
interface TicketModel {
    /** [image] is left out for a request with text only. Fails with [ModelFailure]. */
    suspend fun ask(image: File?, prompt: String, maxTokens: Int): ModelAnswer
}
