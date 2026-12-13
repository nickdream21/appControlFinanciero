package app.controlfinanciero.ui.feature.places

import android.annotation.SuppressLint
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.controlfinanciero.domain.GeoPoint
import app.controlfinanciero.ui.designsystem.PrimaryButton
import app.controlfinanciero.ui.designsystem.Radii
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.TextAction
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import kotlin.math.sqrt

/** Burbuja del mapa: un punto, su etiqueta y un peso entre 0 y 1 que define su tamaño. */
data class MapBubble(val point: GeoPoint, val label: String, val weight: Float)

private const val SOURCE = "gastos"
private const val STYLE_LIGHT = "https://tiles.openfreemap.org/styles/positron"
private const val STYLE_DARK = "https://tiles.openfreemap.org/styles/dark"
private val LIMA = LatLng(-12.0464, -77.0428)

/** MapView de MapLibre atado al ciclo de vida de la pantalla. */
@SuppressLint("ClickableViewAccessibility")
@Composable
private fun rememberMapView(): MapView {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply {
            onCreate(null)
            // Dentro de una lista, el mapa se queda con el gesto para poder arrastrarlo.
            setOnTouchListener { view, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) view.parent?.requestDisallowInterceptTouchEvent(true)
                false
            }
        }
    }
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }
    return mapView
}

/**
 * Mapa con una burbuja por zona de gasto. El tamaño es proporcional al monto y cada burbuja lleva
 * su etiqueta, así que el dato no depende solo del tamaño. Sin conexión queda en blanco; la lista
 * que lo acompaña en pantalla tiene la misma información.
 */
@Composable
fun SpendMap(bubbles: List<MapBubble>, modifier: Modifier = Modifier) {
    val colors = Ui.colors
    val mapView = rememberMapView()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val accent = colors.accent.toArgb()
    val labelColor = colors.label.toArgb()
    val haloColor = colors.surface.toArgb()
    val styleUrl = if (colors.isDark) STYLE_DARK else STYLE_LIGHT

    DisposableEffect(mapView, styleUrl) {
        mapView.getMapAsync { loaded ->
            loaded.uiSettings.isRotateGesturesEnabled = false
            loaded.uiSettings.isTiltGesturesEnabled = false
            loaded.setStyle(Style.Builder().fromUri(styleUrl)) { loadedStyle ->
                loadedStyle.addSource(GeoJsonSource(SOURCE))
                loadedStyle.addLayer(
                    CircleLayer("gastos-circulos", SOURCE).withProperties(
                        PropertyFactory.circleRadius(Expression.get("radius")),
                        PropertyFactory.circleColor(accent),
                        PropertyFactory.circleOpacity(0.32f),
                        PropertyFactory.circleStrokeColor(accent),
                        PropertyFactory.circleStrokeWidth(2f),
                    ),
                )
                loadedStyle.addLayer(
                    SymbolLayer("gastos-etiquetas", SOURCE).withProperties(
                        PropertyFactory.textField(Expression.get("label")),
                        PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                        PropertyFactory.textSize(12f),
                        PropertyFactory.textColor(labelColor),
                        PropertyFactory.textHaloColor(haloColor),
                        PropertyFactory.textHaloWidth(1.6f),
                        PropertyFactory.textAllowOverlap(false),
                        PropertyFactory.textIgnorePlacement(false),
                    ),
                )
                map = loaded
                style = loadedStyle
            }
        }
        onDispose {
            style = null
        }
    }

    // Vuelve a pintar las burbujas y a encuadrar cuando cambian los datos o termina de cargar el estilo.
    DisposableEffect(bubbles, style) {
        val currentStyle = style
        val currentMap = map
        if (currentStyle != null && currentMap != null && currentStyle.isFullyLoaded) {
            val features = bubbles.map { bubble ->
                Feature.fromGeometry(Point.fromLngLat(bubble.point.longitude, bubble.point.latitude)).apply {
                    addNumberProperty("radius", 9f + 27f * sqrt(bubble.weight.coerceIn(0f, 1f)))
                    addStringProperty("label", bubble.label)
                }
            }
            currentStyle.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features))

            val points = bubbles.map { LatLng(it.point.latitude, it.point.longitude) }
            when {
                points.isEmpty() -> currentMap.moveCamera(CameraUpdateFactory.newLatLngZoom(LIMA, 4.5))
                points.distinct().size == 1 -> currentMap.moveCamera(CameraUpdateFactory.newLatLngZoom(points.first(), 12.0))
                else -> runCatching {
                    currentMap.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(points).build(), 110))
                }
            }
        }
        onDispose { }
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier
            .clip(RoundedCornerShape(Radii.lg))
            .semantics { contentDescription = "Mapa de gastos por zona. La lista de abajo muestra los mismos datos." },
    )
}

/** Diálogo a pantalla completa para elegir un punto moviendo el mapa bajo un pin fijo. */
@Composable
fun MapPointPicker(initial: GeoPoint?, onPick: (GeoPoint) -> Unit, onDismiss: () -> Unit) {
    val colors = Ui.colors
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val mapView = rememberMapView()
        var map by remember { mutableStateOf<MapLibreMap?>(null) }
        val styleUrl = if (colors.isDark) STYLE_DARK else STYLE_LIGHT

        DisposableEffect(mapView) {
            mapView.getMapAsync { loaded ->
                loaded.uiSettings.isRotateGesturesEnabled = false
                loaded.uiSettings.isTiltGesturesEnabled = false
                val start = initial?.let { LatLng(it.latitude, it.longitude) } ?: LIMA
                loaded.moveCamera(CameraUpdateFactory.newLatLngZoom(start, if (initial != null) 15.0 else 11.0))
                loaded.setStyle(Style.Builder().fromUri(styleUrl))
                map = loaded
            }
            onDispose { }
        }

        Box(Modifier.fillMaxSize().background(colors.background)) {
            AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
            // La punta del pin marca el centro del mapa.
            Icon(
                Icons.Rounded.Place,
                contentDescription = null,
                tint = colors.negative,
                modifier = Modifier.align(Alignment.Center).size(44.dp).offset(y = (-20).dp),
            )
            Text(
                text = "Mueve el mapa hasta que el pin quede donde gastaste",
                style = Type.subhead,
                color = colors.label,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(Spacing.lg)
                    .clip(RoundedCornerShape(Radii.md))
                    .background(colors.surface)
                    .padding(horizontal = Spacing.lg, vertical = Spacing.md),
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(colors.surface)
                    .navigationBarsPadding()
                    .padding(Spacing.lg),
            ) {
                PrimaryButton("Usar este punto", enabled = map != null) {
                    map?.cameraPosition?.target?.let { onPick(GeoPoint(it.latitude, it.longitude)) }
                    onDismiss()
                }
                TextAction("Cancelar", onClick = onDismiss)
            }
        }
    }
}
