package com.cortins.carlostravels.domain

import java.time.DateTimeException
import java.time.LocalDate

/** Everything a screen needs about one trip. */
data class TripState(
    val trip: Record<Trip>,
    val members: List<Record<Member>> = emptyList(),
    val photos: List<Record<Photo>> = emptyList(),
    val notes: List<Record<Note>> = emptyList(),
    val places: List<Record<Place>> = emptyList(),
    val expenses: List<Record<Expense>> = emptyList(),
    val receipts: List<Record<Receipt>> = emptyList(),
    val readings: List<Record<ReceiptReading>> = emptyList(),
    val myMemberId: String = "",
    /** As stored: deleted ones too, and only the six that were changed. */
    val storedCategories: List<Record<Category>> = emptyList(),
) {
    val categories = CategorySet(storedCategories.associate { it.id to it.value })

    val membersById: Map<String, Member> = members.associate { it.id to it.value }

    /** The trip's calendar days plus any other day that has content. */
    val days: List<String> = run {
        val range = dateRange(trip.value.startDate, trip.value.endDate)
        val content = photos.map { it.value.day } + notes.map { it.value.day } +
            places.map { it.value.day } + expenses.map { it.value.day }
        (range + content).filter { it.isNotEmpty() }.distinct().sorted()
    }

    val pending: List<PendingReceipt> = Receipts.pending(receipts, readings, expenses)

    val duplicatedReceipts: Set<String> = Receipts.duplicatedConfirmations(expenses)

    val totals: Totals = Ledger.totals(
        expenses.map { it.value },
        trip.value.baseCurrency,
        members.map { it.id },
        categories,
    )

    private val placesById = places.associateBy { it.id }

    /** The place a photo is shown with: one that still exists, on the same day. */
    fun placeOf(photo: Photo): String? = photo.placeId?.takeIf { placesById[it]?.value?.day == photo.day }

    fun photosAt(placeId: String): List<Record<Photo>> = photos.filter { placeOf(it.value) == placeId }

    /** A short label for a day: the name of the first place visited, if any. */
    fun dayPlace(day: String): String? =
        places.filter { it.value.day == day }.minByOrNull { it.value.visitedAt }?.value?.name

    fun isMemberInUse(id: String): Boolean =
        expenses.any { it.value.payerId == id || id in it.value.participantIds }

    companion object {
        private const val MAX_DAYS = 366L

        fun dateRange(start: String, end: String): List<String> = try {
            val first = LocalDate.parse(start)
            val last = LocalDate.parse(end)
            generateSequence(first) { it.plusDays(1) }
                .takeWhile { !it.isAfter(last) }
                .take(MAX_DAYS.toInt())
                .map { it.toString() }
                .toList()
        } catch (_: DateTimeException) {
            emptyList()
        }
    }
}
