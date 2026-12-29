package com.cortins.carlostravels.domain

/** A ticket that no live expense refers to yet. Derived, never stored. */
data class PendingReceipt(
    val receipt: Record<Receipt>,
    val state: State,
    /** The successful reading to propose, when there is one. */
    val proposal: ReceiptReading?,
    /** What a failed reading did make out, for whoever fills the ticket by hand. */
    val partial: ReceiptReading? = null,
) {
    enum class State { WAITING, READY, FAILED }
}

object Receipts {
    const val MAX_FAILED_ATTEMPTS_PER_DEVICE = 2

    fun pending(
        receipts: List<Record<Receipt>>,
        readings: List<Record<ReceiptReading>>,
        expenses: List<Record<Expense>>,
    ): List<PendingReceipt> {
        val confirmed = expenses.mapNotNullTo(mutableSetOf()) { it.value.receiptMediaId }
        val byReceipt = readings.groupBy { it.value.receiptId }
        return receipts
            .filter { it.value.mediaId !in confirmed }
            .sortedWith(compareBy({ it.value.createdAt }, { it.id }))
            .map { receipt ->
                val own = byReceipt[receipt.id].orEmpty()
                val best = own.filter { it.value.ok }.maxByOrNull { it.hlc }
                val state = when {
                    best != null -> PendingReceipt.State.READY
                    own.isNotEmpty() -> PendingReceipt.State.FAILED
                    else -> PendingReceipt.State.WAITING
                }
                PendingReceipt(
                    receipt, state, best?.value,
                    if (best != null) null else own.maxByOrNull { it.hlc }?.value,
                )
            }
    }

    /**
     * Next ticket this device should try to read: pending, without a successful reading, failed
     * here fewer than twice and not yet tried in this session.
     */
    fun nextToRead(
        pending: List<PendingReceipt>,
        readings: List<Record<ReceiptReading>>,
        deviceId: String,
        skip: Set<String>,
    ): PendingReceipt? = pending.firstOrNull { item ->
        item.state != PendingReceipt.State.READY &&
            item.receipt.id !in skip &&
            readings.count {
                it.value.receiptId == item.receipt.id && it.value.readerDeviceId == deviceId && !it.value.ok
            } < MAX_FAILED_ATTEMPTS_PER_DEVICE
    }

    /** Ticket media ids confirmed by more than one live expense. */
    fun duplicatedConfirmations(expenses: List<Record<Expense>>): Set<String> =
        expenses.mapNotNull { it.value.receiptMediaId }
            .groupingBy { it }.eachCount()
            .filterValues { it > 1 }.keys
}
