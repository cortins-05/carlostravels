package com.cortins.carlostravels.ui.map

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cortins.carlostravels.R
import com.cortins.carlostravels.data.media.ImageMath
import com.cortins.carlostravels.domain.Stop
import com.cortins.carlostravels.ui.motion.LocalReducedMotion
import com.cortins.carlostravels.ui.motion.Motion
import com.cortins.carlostravels.ui.components.SecondaryButton
import com.cortins.carlostravels.ui.theme.Palette
import com.cortins.carlostravels.ui.theme.Type
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val ROUTE_SOURCE = "trip-route"
private const val PIN_SOURCE = "trip-pins"
private const val MARKER_SOURCE = "trip-marker"
private const val MARKER_IMAGE = "trip-marker-image"

/** OpenFreeMap's Liberty style drawn by MapLibre Native. */
class MapLibreRenderer(private val thumbnail: (String) -> File) : MapRenderer {

    @Composable
    override fun Render(content: MapContent, modifier: Modifier) {
        val context = LocalContext.current
        val density = LocalDensity.current.density
        val current by rememberUpdatedState(content)
        var map by remember { mutableStateOf<MapLibreMap?>(null) }
        var style by remember { mutableStateOf<Style?>(null) }
        var failed by remember { mutableStateOf(false) }
        val description = stringResource(R.string.map_description)

        val view = remember {
            MapLibre.getInstance(context)
            // Texture mode so the map composes correctly with the rest of the screen.
            val options = MapLibreMapOptions.createFromAttributes(context)
                .textureMode(true)
                .attributionGravity(Gravity.TOP or Gravity.END)
                .logoEnabled(false)
            MapView(context, options)
        }

        fun loadStyle(target: MapLibreMap) {
            failed = false
            style = null
            target.setStyle(Style.Builder().fromUri(STYLE_URL)) {
                decorate(it, density)
                style = it
                failed = false
            }
        }

        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(view, lifecycle) {
            view.onCreate(Bundle())
            var started = false
            var resumed = false
            var disposed = false
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> { view.onStart(); started = true }
                    Lifecycle.Event.ON_RESUME -> { view.onResume(); resumed = true }
                    Lifecycle.Event.ON_PAUSE -> { view.onPause(); resumed = false }
                    Lifecycle.Event.ON_STOP -> { view.onStop(); started = false }
                    else -> Unit
                }
            }
            // A new observer is brought up to the current state by the lifecycle itself.
            lifecycle.addObserver(observer)
            val memory = object : ComponentCallbacks2 {
                override fun onTrimMemory(level: Int) = view.onLowMemory()
                override fun onConfigurationChanged(newConfig: Configuration) = Unit

                @Deprecated("Deprecated in Android")
                override fun onLowMemory() = view.onLowMemory()
            }
            context.registerComponentCallbacks(memory)
            view.addOnDidFailLoadingMapListener { failed = true }
            view.getMapAsync { ready ->
                if (disposed) return@getMapAsync
                map = ready
                ready.uiSettings.isRotateGesturesEnabled = false
                ready.addOnMapClickListener { at ->
                    val pick = current.onPick
                    if (pick != null) {
                        pick(GeoPoint(at.latitude, at.longitude))
                        true
                    } else {
                        val hit = ready.queryRenderedFeatures(ready.projection.toScreenLocation(at), PIN_SOURCE)
                        val index = hit.firstOrNull()?.getNumberProperty("index")?.toInt()
                        val stop = index?.let(current.stops::getOrNull)
                        stop?.let(current.onStopClick)
                        stop != null
                    }
                }
                val start = current.start ?: current.marker
                if (start != null) {
                    ready.cameraPosition = CameraPosition.Builder().target(LatLng(start.lat, start.lng)).zoom(13.0).build()
                }
                loadStyle(ready)
            }
            onDispose {
                disposed = true
                lifecycle.removeObserver(observer)
                context.unregisterComponentCallbacks(memory)
                if (resumed) view.onPause()
                if (started) view.onStop()
                view.onDestroy()
            }
        }

        LaunchedEffect(style, content.stops) {
            val target = style ?: return@LaunchedEffect
            val stops = content.stops
            val pins = withContext(Dispatchers.IO) {
                stops.map { stop -> pinBitmap(stop, stop.photoMediaIds.firstOrNull()?.let(thumbnail), density) }
            }
            if (!target.isFullyLoaded) return@LaunchedEffect
            pins.forEachIndexed { index, bitmap -> target.addImage("pin-$index", bitmap) }
            target.getSourceAs<GeoJsonSource>(PIN_SOURCE)?.setGeoJson(
                FeatureCollection.fromFeatures(
                    stops.mapIndexed { index, stop ->
                        Feature.fromGeometry(Point.fromLngLat(stop.lng, stop.lat)).apply {
                            addStringProperty("icon", "pin-$index")
                            addNumberProperty("index", index)
                        }
                    },
                ),
            )
            val route = stops.map { Point.fromLngLat(it.lng, it.lat) }
            target.getSourceAs<GeoJsonSource>(ROUTE_SOURCE)?.setGeoJson(
                FeatureCollection.fromFeatures(
                    if (route.size > 1) listOf(Feature.fromGeometry(LineString.fromLngLats(route))) else emptyList(),
                ),
            )
        }

        LaunchedEffect(style, content.marker) {
            val target = style?.takeIf { it.isFullyLoaded } ?: return@LaunchedEffect
            target.getSourceAs<GeoJsonSource>(MARKER_SOURCE)?.setGeoJson(
                FeatureCollection.fromFeatures(
                    listOfNotNull(content.marker?.let { Feature.fromGeometry(Point.fromLngLat(it.lng, it.lat)) }),
                ),
            )
        }

        val reduced = LocalReducedMotion.current
        LaunchedEffect(map, style, content.focus, content.stops) {
            val target = map ?: return@LaunchedEffect
            if (style == null || content.onPick != null) return@LaunchedEffect
            val wanted = content.focus.ifEmpty { content.stops }.map { LatLng(it.lat, it.lng) }
            when {
                wanted.isEmpty() -> Unit
                wanted.distinct().size == 1 ->
                    target.fly(CameraUpdateFactory.newLatLngZoom(wanted.first(), 13.0), reduced)
                // Posted: the view must be measured before fitting bounds.
                else -> view.post {
                    val bounds = LatLngBounds.Builder().includes(wanted).build()
                    target.fly(CameraUpdateFactory.newLatLngBounds(bounds, (56 * density).toInt()), reduced)
                }
            }
        }

        Box(modifier.semantics { contentDescription = description }) {
            AndroidView({ view }, Modifier.matchParentSize())
            if (failed && style == null) {
                Column(
                    Modifier.matchParentSize().background(Palette.Sky).padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.map_offline), style = Type.bold, textAlign = TextAlign.Center)
                    SecondaryButton(stringResource(R.string.retry), { map?.let(::loadStyle) })
                }
            }
        }
    }

    /** Tints the style towards the app's palette and adds our layers. */
    private fun decorate(style: Style, density: Float) {
        (style.getLayer("background") as? BackgroundLayer)
            ?.setProperties(PropertyFactory.backgroundColor("#EAF2EE"))
        (style.getLayer("water") as? FillLayer)?.setProperties(PropertyFactory.fillColor("#A9D4E6"))

        style.addSource(GeoJsonSource(ROUTE_SOURCE))
        style.addLayer(
            LineLayer(ROUTE_SOURCE, ROUTE_SOURCE).withProperties(
                PropertyFactory.lineColor("#B01E52"),
                PropertyFactory.lineWidth(3.5f),
                PropertyFactory.lineDasharray(arrayOf(2f, 1.5f)),
            ),
        )
        style.addSource(GeoJsonSource(PIN_SOURCE))
        style.addLayer(
            SymbolLayer(PIN_SOURCE, PIN_SOURCE).withProperties(
                PropertyFactory.iconImage(Expression.get("icon")),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
        style.addImage(MARKER_IMAGE, markerBitmap(density))
        style.addSource(GeoJsonSource(MARKER_SOURCE))
        style.addLayer(
            SymbolLayer(MARKER_SOURCE, MARKER_SOURCE).withProperties(
                PropertyFactory.iconImage(MARKER_IMAGE),
                PropertyFactory.iconAllowOverlap(true),
            ),
        )
    }

    private fun markerBitmap(density: Float): Bitmap {
        val size = (28 * density).toInt()
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = android.graphics.Color.WHITE
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.color = 0xFFB01E52.toInt()
        canvas.drawCircle(size / 2f, size / 2f, size / 2f - 4 * density, paint)
        return bitmap
    }

    /** A round photo with a white rim and the day number in a badge. */
    private fun pinBitmap(stop: Stop, photo: File?, density: Float): Bitmap {
        val circle = 52 * density
        val size = (circle + 8 * density).toInt()
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val centre = size / 2f
        paint.color = android.graphics.Color.WHITE
        canvas.drawCircle(centre, centre, circle / 2, paint)

        val inner = circle / 2 - 3 * density
        val image = photo?.let { ImageMath.decode(it, (circle * 2).toInt()) }
        if (image != null) {
            val shader = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val scale = inner * 2 / minOf(image.width, image.height)
            shader.setLocalMatrix(
                Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(centre - image.width * scale / 2, centre - image.height * scale / 2)
                },
            )
            paint.shader = shader
        } else {
            paint.color = 0xFF0B5D53.toInt()
        }
        canvas.drawCircle(centre, centre, inner, paint)
        paint.shader = null

        val badge = 11 * density
        paint.color = 0xFFB01E52.toInt()
        canvas.drawCircle(size - badge, size - badge, badge, paint)
        paint.color = android.graphics.Color.WHITE
        paint.textSize = 13 * density
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(stop.dayNumber.toString(), size - badge, size - badge - (paint.ascent() + paint.descent()) / 2, paint)
        return bitmap
    }
}

private fun org.maplibre.android.maps.MapLibreMap.fly(update: org.maplibre.android.camera.CameraUpdate, reduced: Boolean) {
    if (reduced) moveCamera(update) else animateCamera(update, Motion.MAP_FLIGHT)
}
