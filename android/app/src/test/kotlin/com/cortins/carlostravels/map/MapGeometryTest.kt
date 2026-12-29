package com.cortins.carlostravels.map

import com.cortins.carlostravels.ui.map.GeoPoint
import com.cortins.carlostravels.ui.map.MapGeometry
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapGeometryTest {
    private val lisbon = GeoPoint(38.7126, -9.13)
    private val belem = GeoPoint(38.6916, -9.216)
    private val sintra = GeoPoint(38.7876, -9.3904)
    private val tokyo = GeoPoint(35.6764, 139.6993)
    private val honolulu = GeoPoint(21.3069, -157.8583)

    @Test
    fun routeBendsBetweenStopsAndEndsOnThem() {
        val route = MapGeometry.route(listOf(lisbon, sintra, belem))
        assertEquals(2, route.size)
        assertEquals(lisbon, route[0].first())
        assertEquals(sintra, route[0].last())
        val middle = route[0][route[0].size / 2]
        assertTrue(abs(middle.lat - (lisbon.lat + sintra.lat) / 2) > 0.001)
    }

    @Test
    fun routeNeedsTwoDifferentPlaces() {
        assertTrue(MapGeometry.route(emptyList()).isEmpty())
        assertTrue(MapGeometry.route(listOf(lisbon)).isEmpty())
        assertTrue(MapGeometry.route(listOf(lisbon, lisbon)).isEmpty())
    }

    @Test
    fun routeCrossesTheDateLineTheShortWay() {
        val curve = MapGeometry.route(listOf(tokyo, honolulu)).single()
        assertTrue(curve.zipWithNext().all { (a, b) -> b.lng > a.lng && b.lng - a.lng < 10 })
        assertEquals(honolulu.lng + 360, curve.last().lng, 1e-9)
    }

    @Test
    fun routeIsDrawnInOrder() {
        val route = MapGeometry.route(listOf(lisbon, sintra, belem))
        assertTrue(MapGeometry.partial(route, 0.0).isEmpty())
        assertEquals(1, MapGeometry.partial(route, 0.4).size)
        assertEquals(route, MapGeometry.partial(route, 1.0))
    }

    @Test
    fun framingKeepsToTheSideOfTheWorldWithTheStops() {
        val camera = MapGeometry.frame(listOf(tokyo, honolulu), 340.0, 390.0)!!
        assertTrue(abs(camera.lng) > 160)
        assertTrue(camera.zoom > 1)
    }

    @Test
    fun framingOfOneSpotNoneAndHundreds() {
        assertNull(MapGeometry.frame(emptyList(), 340.0, 390.0))
        assertEquals(13.0, MapGeometry.frame(listOf(lisbon, lisbon), 340.0, 390.0)!!.zoom, 0.0)
        val many = (0 until 500).map { GeoPoint(-80 + it * 0.3, -180 + it * 0.7) }
        val camera = MapGeometry.frame(many, 340.0, 390.0)!!
        assertTrue(camera.zoom in 0.0..15.0 && camera.lat in -85.0..85.0 && camera.lng in -180.0..180.0)
        // A view that has not been measured yet still gets a camera.
        assertTrue(MapGeometry.frame(listOf(lisbon, sintra), 0.0, 0.0)!!.zoom.isFinite())
    }

    @Test
    fun nearbyStopsShareAStickerUntilCloserIn() {
        val points = listOf(lisbon, belem, sintra)
        assertEquals(listOf(listOf(0, 1, 2)), MapGeometry.group(points, 5.0))
        assertEquals(3, MapGeometry.group(points, 13.0).size)
        assertTrue(MapGeometry.separable(points, 5.0))
        // The same hotel on two days cannot be told apart by coming closer.
        assertTrue(!MapGeometry.separable(listOf(lisbon, lisbon), 5.0))
    }

    @Test
    fun theFirstOfTheOrderShowsItsPicture() {
        assertEquals(listOf(listOf(2, 0, 1)), MapGeometry.group(listOf(lisbon, belem, sintra), 5.0, listOf(2, 0, 1)))
    }

    @Test
    fun groupingWorksAcrossTheDateLine() {
        val points = listOf(GeoPoint(0.0, 179.999), GeoPoint(0.0, -179.999))
        assertEquals(1, MapGeometry.group(points, 10.0).size)
    }

    @Test
    fun hundredsOfStopsOnOneSpotAreOneSticker() {
        assertEquals(500, MapGeometry.group(List(500) { lisbon }, 17.0).single().size)
    }
}
