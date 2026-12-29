package com.cortins.carlostravels.ui.map

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.tan

/**
 * The arithmetic of the trip map, without the map library: the curved route, the camera that frames
 * some points and which stickers are too close to tell apart. iOS has the same rules in CarlosCore.
 */
object MapGeometry {
    /** Width of the whole world at zoom 0, in dp. */
    private const val TILE = 512.0
    private const val MAX_LAT = 85.0511
    private const val BEND = 0.16
    private const val STEPS = 24

    /** Stops closer than this on screen share one sticker. */
    const val GROUP_DP = 52.0

    /** Closest the camera goes to tell grouped stops apart. */
    const val SEPARATE_ZOOM = 17.0

    data class Camera(val lat: Double, val lng: Double, val zoom: Double)

    /** Web Mercator, the whole world in 0..1 both ways. */
    private fun x(lng: Double) = (lng + 180) / 360

    private fun y(lat: Double): Double {
        val clamped = lat.coerceIn(-MAX_LAT, MAX_LAT)
        return (1 - ln(tan(PI / 4 + clamped * PI / 360)) / PI) / 2
    }

    private fun lat(y: Double) = (2 * atan(exp((1 - 2 * y) * PI)) - PI / 2) * 180 / PI

    /**
     * One gentle curve from each point to the next, going the short way round: across the date
     * line the longitudes run past 180 and do not jump. Repeated points add nothing.
     */
    fun route(points: List<GeoPoint>): List<List<GeoPoint>> = points.zipWithNext().mapNotNull { (from, to) ->
        val lng = to.lng - 360 * round((to.lng - from.lng) / 360)
        if (from.lat == to.lat && from.lng == lng) return@mapNotNull null
        val ax = x(from.lng)
        val ay = y(from.lat)
        val bx = x(lng)
        val by = y(to.lat)
        val cx = (ax + bx) / 2 - (by - ay) * BEND
        val cy = (ay + by) / 2 + (bx - ax) * BEND
        buildList {
            add(from)
            for (step in 1 until STEPS) {
                val t = step.toDouble() / STEPS
                val u = 1 - t
                add(
                    GeoPoint(
                        lat(u * u * ay + 2 * u * t * cy + t * t * by),
                        (u * u * ax + 2 * u * t * cx + t * t * bx) * 360 - 180,
                    ),
                )
            }
            add(GeoPoint(to.lat, lng))
        }
    }

    /** The first [progress] (0..1) of the route, each curve taking the same time. */
    fun partial(route: List<List<GeoPoint>>, progress: Double): List<List<GeoPoint>> {
        val reached = progress.coerceIn(0.0, 1.0) * route.size
        return route.mapIndexedNotNull { index, curve ->
            val share = (reached - index).coerceIn(0.0, 1.0)
            val count = (share * (curve.size - 1)).toInt() + 1
            curve.take(count).takeIf { it.size > 1 }
        }
    }

    /**
     * The camera that shows every point in a view of [width] by [height] dp, leaving [padding] on
     * each side. It takes the smallest arc that holds all the longitudes, so that a trip across the
     * date line is not framed as the rest of the world. Points on one spot get [closeZoom].
     */
    fun frame(
        points: List<GeoPoint>,
        width: Double,
        height: Double,
        padding: Double = 56.0,
        closeZoom: Double = 13.0,
        maxZoom: Double = 15.0,
    ): Camera? {
        if (points.isEmpty()) return null
        val xs = points.map { x(it.lng).mod(1.0) }.sorted()
        // The widest empty stretch of longitudes is what stays out of view.
        var gap = xs.first() + 1 - xs.last()
        var west = xs.first()
        for (i in 1 until xs.size) {
            if (xs[i] - xs[i - 1] > gap) {
                gap = xs[i] - xs[i - 1]
                west = xs[i]
            }
        }
        val spanX = 1 - gap
        val ys = points.map { y(it.lat) }
        val spanY = ys.max() - ys.min()
        val centreLng = ((west + spanX / 2).mod(1.0)) * 360 - 180
        val centreLat = lat((ys.max() + ys.min()) / 2)
        val zoom = if (spanX < 1e-9 && spanY < 1e-9) {
            closeZoom
        } else {
            val freeWidth = (width - 2 * padding).coerceAtLeast(40.0)
            val freeHeight = (height - 2 * padding).coerceAtLeast(40.0)
            log2(minOf(freeWidth / (spanX * TILE), freeHeight / (spanY * TILE))).coerceIn(0.0, maxZoom)
        }
        return Camera(centreLat, centreLng, zoom)
    }

    private fun apart(a: GeoPoint, b: GeoPoint, zoom: Double): Double {
        val dx = (x(a.lng) - x(b.lng)).mod(1.0)
        return hypot(minOf(dx, 1 - dx), y(a.lat) - y(b.lat)) * TILE * 2.0.pow(zoom)
    }

    /**
     * Indices of [points] that share a sticker at [zoom]. A group forms around the first of its
     * members, so [order] decides which one shows its picture.
     */
    fun group(points: List<GeoPoint>, zoom: Double, order: List<Int> = points.indices.toList()): List<List<Int>> {
        val groups = mutableListOf<MutableList<Int>>()
        for (index in order) {
            val near = groups.firstOrNull { apart(points[it.first()], points[index], zoom) < GROUP_DP }
            if (near != null) near += index else groups += mutableListOf(index)
        }
        return groups
    }

    /** True when coming closer than [zoom] splits these points into more than one sticker. */
    fun separable(points: List<GeoPoint>, zoom: Double): Boolean =
        zoom < SEPARATE_ZOOM - 0.5 && group(points, SEPARATE_ZOOM).size > 1
}
