package com.cortins.carlostravels.domain

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A spot on the map: photos and places of one day that are close to each other. */
data class Stop(
    val dayNumber: Int,
    val day: String,
    val lat: Double,
    val lng: Double,
    val name: String?,
    val photoMediaIds: List<String>,
    val time: Long,
)

object Stops {
    private const val SAME_STOP_METRES = 350.0
    private const val EARTH_RADIUS_METRES = 6_371_000.0

    private data class Point(
        val day: String,
        val time: Long,
        val lat: Double,
        val lng: Double,
        val mediaId: String? = null,
        val name: String? = null,
    )

    /** Stops in chronological order, which is also the order of the route line. */
    fun of(state: TripState): List<Stop> {
        val points = mutableListOf<Point>()
        points += state.photos.mapNotNull { record ->
            val photo = record.value
            val lat = photo.lat ?: return@mapNotNull null
            val lng = photo.lng ?: return@mapNotNull null
            Point(photo.day, photo.takenAt, lat, lng, mediaId = photo.mediaId)
        }
        points += state.places.map {
            Point(it.value.day, it.value.visitedAt, it.value.lat, it.value.lng, name = it.value.name)
        }
        // Data from other phones is not trusted: the map library throws on a bad position.
        points.removeAll { !isRealPosition(it.lat, it.lng) }
        val days = state.days
        return points.groupBy { it.day }.toSortedMap().flatMap { (day, ofDay) ->
            val groups = mutableListOf<MutableList<Point>>()
            for (point in ofDay.sortedBy { it.time }) {
                val near = groups.firstOrNull { distanceMetres(it.first(), point) <= SAME_STOP_METRES }
                if (near != null) near += point else groups += mutableListOf(point)
            }
            groups.map { group ->
                Stop(
                    dayNumber = days.indexOf(day) + 1,
                    day = day,
                    lat = group.first().lat,
                    lng = group.first().lng,
                    name = group.firstNotNullOfOrNull { it.name },
                    photoMediaIds = group.mapNotNull { it.mediaId },
                    time = group.first().time,
                )
            }
        }
    }

    private fun distanceMetres(a: Point, b: Point): Double {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLat = lat2 - lat1
        val dLng = Math.toRadians(b.lng - a.lng)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * EARTH_RADIUS_METRES * asin(min(1.0, sqrt(h)))
    }
}
