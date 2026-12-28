package com.personal.fitcoach.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.personal.fitcoach.domain.track.TrackPoint
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val ROUTE_SOURCE = "fitcoach-route"
private const val START_SOURCE = "fitcoach-start"
private const val FINISH_SOURCE = "fitcoach-finish"
private const val ROUTE_LAYER = "fitcoach-route-line"
private const val START_LAYER = "fitcoach-start-dot"
private const val FINISH_LAYER = "fitcoach-finish-dot"
private const val START_COLOR = "#2E7D32"
private const val FINISH_COLOR = "#C62828"
private const val ROUTE_COLOR = "#0B57D0"

/** Map card with the route line and start/finish markers. */
@Composable
fun RouteMapCard(points: List<TrackPoint>, modifier: Modifier = Modifier) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column {
            RouteMap(
                points = points,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LegendDot(color = Color(0xFF2E7D32))
                Text("Start", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.width(8.dp))
                LegendDot(color = Color(0xFFC62828))
                Text("Finish", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.weight(1f))
                Text(
                    text = "Route",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color) {
    Box(
        modifier = Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
private fun RouteMap(points: List<TrackPoint>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentPoints by rememberUpdatedState(points)
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDestroy()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { mapView },
        update = { view ->
            // Load the style and add the route only once for this MapView.
            if (view.tag == null) {
                view.tag = "map-requested"
                view.getMapAsync { map ->
                    map.setStyle(STYLE_URL) { style ->
                        drawRoute(map, style, currentPoints)
                    }
                }
            }
        }
    )
}

private fun drawRoute(map: MapLibreMap, style: Style, points: List<TrackPoint>) {
    val latLngs = points.map { Point.fromLngLat(it.lon, it.lat) }
    if (latLngs.size < 2) return

    style.addSource(
        GeoJsonSource(ROUTE_SOURCE, FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(latLngs))))
    )
    style.addSource(
        GeoJsonSource(START_SOURCE, FeatureCollection.fromFeature(Feature.fromGeometry(latLngs.first())))
    )
    style.addSource(
        GeoJsonSource(FINISH_SOURCE, FeatureCollection.fromFeature(Feature.fromGeometry(latLngs.last())))
    )
    style.addLayer(
        LineLayer(ROUTE_LAYER, ROUTE_SOURCE).withProperties(
            PropertyFactory.lineColor(ROUTE_COLOR),
            PropertyFactory.lineWidth(5f),
            PropertyFactory.lineCap("round"),
            PropertyFactory.lineJoin("round")
        )
    )
    style.addLayer(circleLayer(START_LAYER, START_SOURCE, START_COLOR))
    style.addLayer(circleLayer(FINISH_LAYER, FINISH_SOURCE, FINISH_COLOR))

    val bounds = LatLngBounds.Builder().apply {
        for (point in points) include(LatLng(point.lat, point.lon))
    }.build()
    map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, 48), 400)
}

private fun circleLayer(layerId: String, sourceId: String, color: String): CircleLayer =
    CircleLayer(layerId, sourceId).withProperties(
        PropertyFactory.circleRadius(8f),
        PropertyFactory.circleColor(color),
        PropertyFactory.circleStrokeColor("#FFFFFF"),
        PropertyFactory.circleStrokeWidth(3f)
    )
