package com.cortins.carlostravels.receipts

/** How the download of the model goes, in bytes. [total] is null when it is not known. */
data class ModelDownload(val done: Long, val total: Long? = null) {
    /** Between 0 and 1, or null without a total. */
    val fraction: Float? get() = total?.let { (done.toDouble() / it).toFloat().coerceIn(0f, 1f) }

    /**
     * This news after [previous]. It never goes backwards. A total is believed only for a download
     * started here: of one already under way, what is announced may be just what is left. One that
     * turns out too small is not the total either.
     */
    fun after(previous: ModelDownload?, resumed: Boolean): ModelDownload {
        val reached = maxOf(done, previous?.done ?: 0L)
        // Once dropped it stays dropped.
        val announced = if (previous == null || previous.done == 0L) total ?: previous?.total else previous.total
        return ModelDownload(reached, announced?.takeIf { !resumed && it > 0 && reached <= it })
    }
}
