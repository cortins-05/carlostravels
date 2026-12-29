package com.cortins.carlostravels.domain

import java.time.DateTimeException
import java.time.LocalDate

/** Which page of the diary a photo being added goes to. */
object PhotoDay {
    /** The eve and the day after also belong to a trip: night flights, late returns. */
    private const val MARGIN_DAYS = 1L

    data class Landing(val day: String, val takenAt: Long, val outsideTrip: Boolean)

    /**
     * The date the photo carries, if the trip was happening then. Otherwise the page being looked
     * at, keeping the time of day: a camera with a wrong clock or a picture from another year must
     * not add a page years away from the trip.
     */
    fun of(photoDay: String?, takenAt: Long?, trip: Trip, openDay: String, now: Long): Landing {
        if (photoDay == null || takenAt == null) return Landing(openDay, Dates.onDay(openDay, takenAt ?: now), false)
        if (photoDay == openDay || within(photoDay, trip)) return Landing(photoDay, takenAt, false)
        return Landing(openDay, Dates.onDay(openDay, takenAt), true)
    }

    private fun within(day: String, trip: Trip): Boolean = try {
        val date = LocalDate.parse(day)
        date >= LocalDate.parse(trip.startDate).minusDays(MARGIN_DAYS) &&
            date <= LocalDate.parse(trip.endDate).plusDays(MARGIN_DAYS)
    } catch (_: DateTimeException) {
        true // Without readable trip dates there is nothing to compare with.
    }
}
