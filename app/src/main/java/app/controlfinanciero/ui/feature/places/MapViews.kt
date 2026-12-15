package app.controlfinanciero.ui.feature.places

import kotlinx.coroutines.launch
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
import androidx.compose.runtime.rememberUpdatedState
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
/** [color]: color ARGB de la burbuja (la categoría que más pesa en la zona); null usa el de la app. */
data class MapBubble(val point: GeoPoint, val label: String, val weight: Float, val color: Long? = null)

private const val SOURCE = "gastos"
// Estilo a color con calles, parques y lugares (restaurantes, hospitales, tiendas) con su ícono y
// nombre. Se usa también con el tema oscuro: el estilo oscuro no trae lugares y casi no se lee.
private const val STYLE = "https://tiles.openfreemap.org/styles/liberty"
private const val LABEL_COLOR = 0xFF1C1C1E.toInt()
private const val HALO_COLOR = 0xFFFFFFFF.toInt()
private val LIMA = LatLng(-12.0464, -77.0428)

/**
 * El estilo trae los nombres en inglés ("Ricardo Palma Avenue"). Aquí se cambian por el nombre
 * local de cada calle y lugar, que es como se conocen. Las capas sin nombre (números de ruta) no se tocan.
 */
private fun useLocalNames(style: Style) {
    val localName = Expression.coalesce(Expression.get("name:es"), Expression.get("name"), Expression.get("name:latin"))
    for (layer in style.layers) {
        if (layer !is SymbolLayer) continue
        runCatching {
            val current = layer.textField.expression?.toString() ?: layer.textField.value?.toString() ?: return@runCatching
            if ("name" in current && "ref" !in current) layer.setProperties(PropertyFactory.textField(localName))
        }
    }
}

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
fun SpendMap(
    bubbles: List<MapBubble>,
    modifier: Modifier = Modifier,
    /** Punto al que acercarse (una zona elegida en la lista); null no mueve el mapa. */
    focus: GeoPoint? = null,
    /** Cambiarlo vuelve a encuadrar todas las burbujas. */
    recenter: Int = 0,
    onBubbleClick: ((Int) -> Unit)? = null,
) {
    val onClick by rememberUpdatedState(onBubbleClick)
    // Solo se encuadra de nuevo cuando cambian los puntos, no cuando cambia un monto: así no se
    // pierde el acercamiento que hizo el usuario.
    var framed by remember { mutableStateOf<Pair<List<GeoPoint>, Int>?>(null) }
    val colors = Ui.colors
    val mapView = rememberMapView()
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val accent = colors.accent.toArgb()
    val styleUrl = STYLE

    DisposableEffect(mapView, styleUrl) {
        mapView.getMapAsync { loaded ->
            loaded.uiSettings.isRotateGesturesEnabled = false
            loaded.uiSettings.isTiltGesturesEnabled = false
            loaded.setStyle(Style.Builder().fromUri(styleUrl)) { loadedStyle ->
                useLocalNames(loadedStyle)
                loadedStyle.addSource(GeoJsonSource(SOURCE))
                loadedStyle.addLayer(
                    CircleLayer("gastos-circulos", SOURCE).withProperties(
                        PropertyFactory.circleRadius(Expression.get("radius")),
                        PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
                        PropertyFactory.circleOpacity(0.36f),
                        PropertyFactory.circleStrokeColor(Expression.toColor(Expression.get("color"))),
                        PropertyFactory.circleStrokeWidth(2f),
                    ),
                )
                loadedStyle.addLayer(
                    SymbolLayer("gastos-etiquetas", SOURCE).withProperties(
                        PropertyFactory.textField(Expression.get("label")),
                        PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                        PropertyFactory.textSize(12f),
                        PropertyFactory.textColor(LABEL_COLOR),
                        PropertyFactory.textHaloColor(HALO_COLOR),
                        PropertyFactory.textHaloWidth(1.6f),
                        PropertyFactory.textAllowOverlap(false),
                        PropertyFactory.textIgnorePlacement(false),
                    ),
                )
                map = loaded
                style = loadedStyle
            }
            // Tocar una burbuja abre los gastos de esa zona.
            loaded.addOnMapClickListener { where ->
                val hit = loaded.queryRenderedFeatures(loaded.projection.toScreenLocation(where), "gastos-circulos").firstOrNull()
                val index = hit?.getNumberProperty("index")?.toInt()
                if (index != null) onClick?.invoke(index)
                index != null
            }
        }
        onDispose {
            style = null
        }
    }

    // Vuelve a pintar las burbujas y a encuadrar cuando cambian los datos o termina de cargar el estilo.
    DisposableEffect(bubbles, style, recenter) {
        val currentStyle = style
        val currentMap = map
        if (currentStyle != null && currentMap != null && currentStyle.isFullyLoaded) {
            val features = bubbles.mapIndexed { index, bubble ->
                Feature.fromGeometry(Point.fromLngLat(bubble.point.longitude, bubble.point.latitude)).apply {
                    addNumberProperty("index", index)
                    addNumberProperty("radius", 9f + 27f * sqrt(bubble.weight.coerceIn(0f, 1f)))
                    addStringProperty("label", bubble.label)
                    addStringProperty("color", "#%06X".format((bubble.color?.toInt() ?: accent) and 0xFFFFFF))
                }
            }
            currentStyle.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features))

            val key = bubbles.map { it.point } to recenter
            val points = bubbles.map { LatLng(it.point.latitude, it.point.longitude) }
            if (framed != key) when {
                points.isEmpty() -> currentMap.moveCamera(CameraUpdateFactory.newLatLngZoom(LIMA, 4.5))
                points.distinct().size == 1 -> currentMap.moveCamera(CameraUpdateFactory.newLatLngZoom(points.first(), 12.0))
                else -> runCatching {
                    currentMap.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(points).build(), 110))
                }
            }
            framed = key
        }
        onDispose { }
    }

    DisposableEffect(focus, map) {
        val target = focus
        if (target != null) map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(target.latitude, target.longitude), 13.5))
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
fun MapPointPicker(
    initial: GeoPoint?,
    onPick: (GeoPoint) -> Unit,
    onDismiss: () -> Unit,
    /** Si se da, tocar un local del mapa (restaurante, tienda) lo elige y entrega su nombre. */
    onPickPlace: ((String) -> Unit)? = null,
    /** Dónde abrir el mapa si no hay [initial]: la ciudad base o el último gasto con lugar. */
    fallback: GeoPoint? = null,
    /** Si se da, aparece "Ir a mi ubicación"; devuelve null si no hay permiso o señal. */
    myLocation: (suspend () -> GeoPoint?)? = null,
) {
    val colors = Ui.colors
    var placeName by remember { mutableStateOf<String?>(null) }
    var offline by remember { mutableStateOf(false) }
    var locating by remember { mutableStateOf(false) }
    var locationFailed by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val mapView = rememberMapView()
        var map by remember { mutableStateOf<MapLibreMap?>(null) }
        val styleUrl = STYLE

        DisposableEffect(mapView) {
            // Sin internet el mapa queda en gris: se avisa en vez de dejar la pantalla muda.
            mapView.addOnDidFailLoadingMapListener { offline = true }
            mapView.addOnDidFinishLoadingStyleListener { offline = false }
            mapView.getMapAsync { loaded ->
                loaded.uiSettings.isRotateGesturesEnabled = false
                loaded.uiSettings.isTiltGesturesEnabled = false
                // Sin punto previo se abre cerca de donde el usuario se mueve, no siempre en Lima.
                val near = initial ?: fallback
                val start = near?.let { LatLng(it.latitude, it.longitude) } ?: LIMA
                loaded.moveCamera(CameraUpdateFactory.newLatLngZoom(start, if (initial != null) 16.5 else if (fallback != null) 13.0 else 11.0))
                loaded.setStyle(Style.Builder().fromUri(styleUrl)) { useLocalNames(it) }
                if (onPickPlace != null) {
                    loaded.addOnMapClickListener { where ->
                        val layers = loaded.style?.layers.orEmpty().map { it.id }.filter { it.startsWith("poi") }.toTypedArray()
                        val place = if (layers.isEmpty()) null else {
                            loaded.queryRenderedFeatures(loaded.projection.toScreenLocation(where), *layers)
                                .firstOrNull { it.hasNonNullValueForProperty("name") }
                        }
                        val name = place?.let { if (it.hasNonNullValueForProperty("name:es")) it.getStringProperty("name:es") else it.getStringProperty("name") }
                        if (name != null) {
                            placeName = name
                            val at = (place.geometry() as? Point)?.let { LatLng(it.latitude(), it.longitude()) } ?: where
                            loaded.animateCamera(CameraUpdateFactory.newLatLng(at))
                        }
                        name != null
                    }
                    // Si el mapa se mueve a mano, el pin ya no está sobre ese local.
                    loaded.addOnCameraMoveStartedListener { reason ->
                        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) placeName = null
                    }
                }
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
                text = when {
                    offline -> "El mapa no cargó: revisa tu conexión. Igual puedes guardar el punto donde está el pin."
                    locationFailed -> "No se pudo obtener tu ubicación. Mueve el mapa hasta donde gastaste."
                    placeName != null -> "Lugar: $placeName"
                    onPickPlace != null -> "Mueve el mapa hasta que el pin quede donde gastaste, o toca un local para elegirlo"
                    else -> "Mueve el mapa hasta que el pin quede donde gastaste"
                },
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
                PrimaryButton(if (placeName != null) "Usar este lugar" else "Usar este punto", enabled = map != null) {
                    map?.cameraPosition?.target?.let { onPick(GeoPoint(it.latitude, it.longitude)) }
                    placeName?.let { onPickPlace?.invoke(it) }
                    onDismiss()
                }
                if (myLocation != null) {
                    TextAction(if (locating) "Buscando tu ubicación…" else "Ir a mi ubicación") {
                        if (!locating) scope.launch {
                            locating = true
                            val here = myLocation()
                            locating = false
                            locationFailed = here == null
                            if (here != null) {
                                placeName = null
                                map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(here.latitude, here.longitude), 16.5))
                            }
                        }
                    }
                }
                TextAction("Cancelar", onClick = onDismiss)
            }
        }
    }
}
