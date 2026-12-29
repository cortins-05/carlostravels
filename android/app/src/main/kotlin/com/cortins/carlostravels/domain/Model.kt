package com.cortins.carlostravels.domain

import kotlinx.serialization.Serializable

/** Entity names as they travel in events. */
object EntityType {
    const val TRIP = "trip"
    const val MEMBER = "member"
    const val PHOTO = "photo"
    const val NOTE = "note"
    const val PLACE = "place"
    const val EXPENSE = "expense"
    const val RECEIPT = "receipt"
    const val RECEIPT_READING = "receiptReading"
}

/** Category codes stored in `expense.category` and `receiptReading.category`. */
object Category {
    const val FOOD = "food"
    const val TRANSPORT = "transport"
    const val LODGING = "lodging"
    const val ACTIVITIES = "activities"
    const val SHOPPING = "shopping"
    const val OTHER = "other"
    val all = listOf(FOOD, TRANSPORT, LODGING, ACTIVITIES, SHOPPING, OTHER)
}

@Serializable
data class Trip(
    val name: String,
    val startDate: String,
    val endDate: String,
    val baseCurrency: String,
    val closedAt: Long? = null,
)

@Serializable
data class Member(val name: String, val color: String)

@Serializable
data class Photo(
    val mediaId: String,
    val authorId: String,
    val takenAt: Long,
    val day: String,
    val lat: Double? = null,
    val lng: Double? = null,
    val caption: String? = null,
    val width: Int,
    val height: Int,
    val original: OriginalFile? = null,
    /** The place it was added to. A place that no longer exists counts as none. */
    val placeId: String? = null,
)

/** The untouched file the system handed over, kept next to the reduced copy. */
@Serializable
data class OriginalFile(val ext: String, val mime: String, val bytes: Long, val sha256: String)

@Serializable
data class Note(
    val authorId: String,
    val text: String,
    val createdAt: Long,
    val day: String,
)

@Serializable
data class Place(
    val authorId: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val visitedAt: Long,
    val day: String,
    val comment: String? = null,
)

@Serializable
data class Expense(
    val authorId: String,
    val payerId: String,
    val title: String,
    val amountMinor: Long,
    val currency: String,
    val rateToBase: String,
    val category: String,
    val day: String,
    val participantIds: List<String>,
    val receiptMediaId: String? = null,
    /** The lines of the ticket, see docs/desglose.md. They never change [amountMinor]. */
    @Serializable(with = ExpenseItemsSerializer::class)
    val items: List<ReceiptItem>? = null,
)

@Serializable
data class Receipt(
    val mediaId: String,
    val authorId: String,
    val createdAt: Long,
    val day: String,
)

@Serializable
data class ReceiptReading(
    val receiptId: String,
    val readerDeviceId: String,
    val readAt: Long,
    val ok: Boolean,
    val merchant: String? = null,
    val date: String? = null,
    val amountMinor: Long? = null,
    val currency: String? = null,
    val category: String? = null,
    @Serializable(with = ReadingItemsSerializer::class)
    val items: List<ReceiptItem>? = null,
)

/** A live entity together with its identity and the clock of the event that produced it. */
data class Record<T>(val id: String, val tripId: String, val value: T, val hlc: String = "")
