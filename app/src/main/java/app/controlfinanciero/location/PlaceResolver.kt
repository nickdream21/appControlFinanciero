package app.controlfinanciero.location

import android.content.Context
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.data.db.AppDatabase
import app.controlfinanciero.data.db.PlaceEntity
import app.controlfinanciero.data.db.TripEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.LocatedSpend
import app.controlfinanciero.domain.Trips
import app.controlfinanciero.domain.point
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Pone nombre de zona a los movimientos con coordenadas y mantiene al día los viajes detectados. */
@Singleton
class PlaceResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val location: LocationProvider,
) {
    /** Programa la resolución para cuando haya conexión. Varias llamadas seguidas se fusionan. */
    fun schedule() {
        val request = OneTimeWorkRequestBuilder<PlaceResolveWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    /** Devuelve false si quedó algo sin resolver por falta de conexión. */
    suspend fun resolvePending(): Boolean {
        val txDao = db.transactionDao()
        val placeDao = db.placeDao()
        val places = placeDao.getAll().toMutableList()
        var complete = true

        for (tx in txDao.getWithoutPlace()) {
            val point = tx.point ?: continue
            // Un punto pegado a una zona conocida no necesita consultar el nombre otra vez.
            var place = places.firstOrNull { it.point.distanceKmTo(point) <= SAME_SPOT_KM }
            if (place == null) {
                val name = try {
                    location.nameOf(point)
                } catch (_: IOException) {
                    complete = false
                    continue
                } ?: continue
                place = places.firstOrNull {
                    it.name == name.name && it.city == name.city && it.point.distanceKmTo(point) <= SAME_ZONE_KM
                } ?: PlaceEntity(
                    name = name.name,
                    city = name.city,
                    region = name.region,
                    country = name.country,
                    latitude = point.latitude,
                    longitude = point.longitude,
                ).let { it.copy(id = placeDao.insert(it)) }.also(places::add)
            }
            txDao.setPlace(tx.id, place.id)
        }
        syncTrips()
        return complete
    }

    /** Recalcula los viajes automáticos a partir de la ciudad base; no toca los editados. */
    suspend fun syncTrips() {
        val home = settings.settings.first().home ?: return
        val cityByPlace = db.placeDao().getAll().associate { it.id to (it.city ?: it.name) }
        val spends = db.transactionDao().getAll().mapNotNull { tx ->
            val point = tx.point ?: return@mapNotNull null
            if (tx.type != TxType.EXPENSE || tx.status != TxStatus.CONFIRMED) return@mapNotNull null
            // Las cuotas siguientes llevan el lugar de la compra, pero ese día no se estuvo allí.
            if ((tx.installmentNumber ?: 1) > 1) return@mapNotNull null
            LocatedSpend(Dates.toDate(tx.occurredAt).toEpochDay(), point, tx.placeId?.let(cityByPlace::get), tx.amountCents)
        }
        db.withTransaction {
            val tripDao = db.tripDao()
            val kept = tripDao.getAll().filter { it.edited || it.dismissed }
            val detected = Trips.detect(spends, home, blocked = kept.map { it.startEpochDay..it.endEpochDay })
            // Los que siguen existiendo conservan su id: borrarlos y recrearlos dejaba en blanco la
            // pantalla del viaje que estuviera abierta.
            val automatic = tripDao.getAll().filter { !it.edited && !it.dismissed }.toMutableList()
            for (trip in detected) {
                val same = automatic.firstOrNull { it.startEpochDay <= trip.endEpochDay && trip.startEpochDay <= it.endEpochDay }
                if (same == null) {
                    tripDao.insert(TripEntity(name = trip.name, startEpochDay = trip.startEpochDay, endEpochDay = trip.endEpochDay))
                } else {
                    automatic.remove(same)
                    val updated = same.copy(name = trip.name, startEpochDay = trip.startEpochDay, endEpochDay = trip.endEpochDay)
                    if (updated != same) tripDao.update(updated)
                }
            }
            if (automatic.isNotEmpty()) tripDao.deleteByIds(automatic.map { it.id })
        }
    }

    private companion object {
        const val WORK_NAME = "resolver_lugares"
        const val SAME_SPOT_KM = 0.4
        const val SAME_ZONE_KM = 8.0
    }
}

class PlaceResolveWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun placeResolver(): PlaceResolver
    }

    override suspend fun doWork(): Result {
        val resolver = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java).placeResolver()
        return try {
            if (resolver.resolvePending() || runAttemptCount >= 4) Result.success() else Result.retry()
        } catch (_: Exception) {
            if (runAttemptCount >= 4) Result.failure() else Result.retry()
        }
    }
}
