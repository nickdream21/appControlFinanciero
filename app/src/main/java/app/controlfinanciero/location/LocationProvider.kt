package app.controlfinanciero.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.domain.GeoPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

data class PlaceName(val name: String, val city: String?, val region: String?, val country: String?)

/**
 * Ubicación del dispositivo con el LocationManager de Android, sin Google Play Services.
 * Nunca lanza: si falta el permiso, está apagado en Ajustes o no hay dato, devuelve null.
 */
@Singleton
class LocationProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsStore,
) {
    private val manager = context.getSystemService(LocationManager::class.java)

    fun hasPermission(): Boolean = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    /** En Android 10+ leer la ubicación con la app cerrada exige un permiso aparte. */
    fun hasBackgroundPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    /** Ubicación para adjuntar a un movimiento; respeta el interruptor de Ajustes. */
    suspend fun forMovement(timeoutMillis: Long = 8_000): GeoPoint? =
        if (settings.settings.first().locationEnabled) current(timeoutMillis) else null

    @SuppressLint("MissingPermission")
    suspend fun current(timeoutMillis: Long = 8_000): GeoPoint? {
        if (manager == null || !hasPermission()) return null
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }.filter { provider -> runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false) }

        // Se pregunta a todos los proveedores a la vez y gana el primero que responda: la red suele
        // contestar en un segundo bajo techo, mientras que el GPS puede tardar o no llegar.
        val fresh = if (providers.isEmpty()) null else withTimeoutOrNull(timeoutMillis) {
            suspendCancellableCoroutine<Location?> { continuation ->
                val signal = CancellationSignal()
                continuation.invokeOnCancellation { signal.cancel() }
                val pending = AtomicInteger(providers.size)
                val answer = { location: Location? ->
                    val last = pending.decrementAndGet() == 0
                    if ((location != null || last) && continuation.isActive) {
                        continuation.resume(location)
                        signal.cancel()
                    }
                }
                providers.forEach { provider ->
                    try {
                        LocationManagerCompat.getCurrentLocation(manager, provider, signal, ContextCompat.getMainExecutor(context)) { answer(it) }
                    } catch (_: Exception) {
                        answer(null)
                    }
                }
            }
        }
        val location = fresh ?: providers
            .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time <= MAX_AGE_MILLIS }
            .maxByOrNull { it.time }
        return location?.let { GeoPoint(it.latitude, it.longitude) }
    }

    /**
     * Nombre del distrito y la ciudad de unas coordenadas, con el Geocoder del sistema.
     * Lanza IOException si no hay conexión, para que quien llama reintente más tarde;
     * devuelve null si el servicio no conoce el lugar.
     */
    suspend fun nameOf(point: GeoPoint): PlaceName? = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) throw IOException("Geocoder no disponible")
        val geocoder = Geocoder(context, Dates.locale)
        val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { continuation ->
                geocoder.getFromLocation(point.latitude, point.longitude, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<android.location.Address>) {
                        if (continuation.isActive) continuation.resume(Result.success(addresses.firstOrNull()))
                    }

                    override fun onError(errorMessage: String?) {
                        if (continuation.isActive) continuation.resume(Result.failure(IOException(errorMessage ?: "Error del geocoder")))
                    }
                })
            }.getOrThrow()
        } else {
            @Suppress("DEPRECATION")
            geocoder.getFromLocation(point.latitude, point.longitude, 1)?.firstOrNull()
        } ?: return@withContext null

        val city = address.locality ?: address.subAdminArea ?: address.adminArea
        val name = address.subLocality ?: address.locality ?: address.subAdminArea ?: address.adminArea ?: return@withContext null
        PlaceName(name, city, address.adminArea, address.countryName)
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val MAX_AGE_MILLIS = 10 * 60_000L
    }
}
