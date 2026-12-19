package com.n4r.earpilot.ui

import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.n4r.earpilot.R
import com.n4r.earpilot.scenario.GeoArea
import com.n4r.earpilot.scenario.lastKnownLocation
import com.n4r.earpilot.scenario.requestCurrentLocation
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.TilesOverlay
import java.io.File
import org.osmdroid.util.GeoPoint as MapPoint

/**
 * The place of an area scenario on an OpenStreetMap map: the user moves the map under a
 * fixed pin and sets the radius, which is drawn as a circle.
 */
@Composable
internal fun MapPickerDialog(
    initial: GeoArea?,
    initialRadius: Int,
    onDismiss: () -> Unit,
    onPick: (latitude: Double, longitude: Double, radiusMeters: Int) -> Unit,
) {
    val context = LocalContext.current
    val start = remember {
        initial?.let { MapPoint(it.latitude, it.longitude) }
            ?: lastKnownLocation(context)?.let { MapPoint(it.latitude, it.longitude) }
    }
    var latitude by remember { mutableDoubleStateOf(start?.latitude ?: 0.0) }
    var longitude by remember { mutableDoubleStateOf(start?.longitude ?: 0.0) }
    var radius by remember { mutableIntStateOf(initialRadius) }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val circleColor = MaterialTheme.colorScheme.primary
    val circle = remember {
        Polygon().apply {
            outlinePaint.color = circleColor.toArgb()
            outlinePaint.strokeWidth = 4f
            fillPaint.color = circleColor.copy(alpha = 0.18f).toArgb()
            setOnClickListener { _, _, _ -> false }
        }
    }
    fun drawCircle(map: MapView) {
        circle.points = Polygon.pointsAsCircle(MapPoint(latitude, longitude), radius.toDouble())
        map.invalidate()
    }
    val mapView = remember {
        Configuration.getInstance().apply {
            // OpenStreetMap asks every app to identify itself; tiles are cached privately.
            userAgentValue = context.packageName
            osmdroidBasePath = File(context.cacheDir, "osmdroid")
            osmdroidTileCache = File(context.cacheDir, "osmdroid/tiles")
        }
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            if (dark) overlayManager.tilesOverlay.setColorFilter(TilesOverlay.INVERT_COLORS)
            controller.setZoom(if (start != null) 16.0 else 2.0)
            controller.setCenter(start ?: MapPoint(0.0, 0.0))
            overlays.add(circle)
        }
    }
    DisposableEffect(mapView) {
        val listener = object : MapListener {
            override fun onScroll(event: ScrollEvent?): Boolean {
                val center = mapView.mapCenter
                latitude = center.latitude
                longitude = center.longitude
                drawCircle(mapView)
                return false
            }

            override fun onZoom(event: ZoomEvent?): Boolean = false
        }
        mapView.addMapListener(listener)
        mapView.onResume()
        drawCircle(mapView)
        onDispose {
            mapView.removeMapListener(listener)
            mapView.onPause()
            mapView.onDetach()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                Text(
                    stringResource(R.string.map_picker_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(16.dp),
                )
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                    AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
                    // The pin's point is its bottom tip, so it is lifted by half its height.
                    Icon(
                        Symbols.Place,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.align(Alignment.Center).size(40.dp).offset(y = (-20).dp),
                    )
                    Text(
                        stringResource(R.string.map_picker_attribution),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.map_picker_hint), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.scenario_radius, radius))
                    Slider(
                        value = radius.toFloat(),
                        onValueChange = {
                            radius = (it / 50).toInt() * 50
                            drawCircle(mapView)
                        },
                        valueRange = 100f..2_000f,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = {
                            requestCurrentLocation(context) { point ->
                                point ?: return@requestCurrentLocation
                                mapView.controller.animateTo(MapPoint(point.latitude, point.longitude), 16.0, 600L)
                            }
                        },
                            shapes = ButtonDefaults.shapes(),) {
                            Icon(Symbols.MyLocation, null)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.map_picker_my_location))
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.action_cancel)) }
                        Button(onClick = { onPick(latitude, longitude, radius) }, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(R.string.scenario_done))
                        }
                    }
                }
            }
        }
    }
}
