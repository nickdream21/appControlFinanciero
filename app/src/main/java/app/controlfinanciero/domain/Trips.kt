package app.controlfinanciero.domain

import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.PlaceEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TripEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import java.time.ZoneId
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoPoint(val latitude: Double, val longitude: Double) {
    /** Distancia en kilómetros sobre la superficie terrestre (fórmula de haversine). */
    fun distanceKmTo(other: GeoPoint): Double {
        val dLat = Math.toRadians(other.latitude - latitude)
        val dLng = Math.toRadians(other.longitude - longitude)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(latitude)) * cos(Math.toRadians(other.latitude)) * sin(dLng / 2).pow(2)
        return 2 * EARTH_RADIUS_KM * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    private companion object {
        const val EARTH_RADIUS_KM = 6371.0
    }
}

val TransactionEntity.point: GeoPoint?
    get() = if (latitude != null && longitude != null) GeoPoint(latitude, longitude) else null

val PlaceEntity.point: GeoPoint get() = GeoPoint(latitude, longitude)

/** Un gasto con ubicación, reducido a lo que la detección de viajes necesita. */
data class LocatedSpend(val epochDay: Long, val point: GeoPoint, val city: String?, val cents: Long)

data class DetectedTrip(val name: String, val startEpochDay: Long, val endEpochDay: Long)

/** [center]: centro de los gastos de la zona, pesado por monto; la burbuja va ahí y no en la primera compra. */
data class PlaceSpend(val place: PlaceEntity, val cents: Long, val count: Int, val fraction: Float, val center: GeoPoint = place.point)

data class TripSummary(
    val trip: TripEntity,
    val totalCents: Long,
    val days: Int,
    val rows: List<TransactionEntity>,
) {
    val perDayCents: Long get() = if (days > 0) totalCents / days else 0
}

object Trips {
    const val AWAY_RADIUS_KM = 60.0
    const val MAX_GAP_DAYS = 2

    /**
     * Agrupa en viajes los gastos hechos a más de [radiusKm] de [home]. Dos gastos "fuera" caen en
     * el mismo viaje si entre ellos hay como mucho [maxGapDays] días sin gastos fuera. El viaje se
     * llama como la ciudad donde más se gastó. Se omiten los rangos que tocan alguno de [blocked]
     * (viajes que el usuario editó o eliminó).
     */
    fun detect(
        spends: List<LocatedSpend>,
        home: GeoPoint,
        radiusKm: Double = AWAY_RADIUS_KM,
        maxGapDays: Int = MAX_GAP_DAYS,
        blocked: List<LongRange> = emptyList(),
    ): List<DetectedTrip> {
        val away = spends.filter { it.point.distanceKmTo(home) > radiusKm }.sortedBy { it.epochDay }
        if (away.isEmpty()) return emptyList()

        val groups = mutableListOf(mutableListOf(away.first()))
        for (spend in away.drop(1)) {
            val last = groups.last().last()
            if (spend.epochDay - last.epochDay <= maxGapDays + 1) groups.last().add(spend) else groups.add(mutableListOf(spend))
        }

        return groups.mapNotNull { group ->
            val start = group.first().epochDay
            val end = group.last().epochDay
            if (blocked.any { it.first <= end && start <= it.last }) return@mapNotNull null
            val city = group.filter { it.city != null }
                .groupBy { it.city!! }
                .maxByOrNull { (_, items) -> items.sumOf { it.cents } }
                ?.key
            DetectedTrip(city ?: "Viaje", start, end)
        }
    }

    fun tripOn(epochDay: Long, trips: List<TripEntity>): TripEntity? =
        trips.firstOrNull { !it.dismissed && epochDay in it.startEpochDay..it.endEpochDay }

    /** Gastos confirmados que pertenecen al viaje: los de sus fechas, salvo los que el usuario sacó. */
    fun summary(trip: TripEntity, txs: List<TransactionEntity>, zone: ZoneId = Dates.zone()): TripSummary {
        val rows = txs.filter { tx ->
            tx.type == TxType.EXPENSE && tx.status == TxStatus.CONFIRMED && !tx.tripExcluded &&
                Dates.toDate(tx.occurredAt, zone).toEpochDay() in trip.startEpochDay..trip.endEpochDay
        }
        return TripSummary(trip, rows.sumOf { it.amountCents }, (trip.endEpochDay - trip.startEpochDay + 1).toInt(), rows)
    }

    /** Gasto por zona, de mayor a menor. Solo cuentan gastos confirmados con zona resuelta. */
    fun byPlace(txs: List<TransactionEntity>, places: List<PlaceEntity>): List<PlaceSpend> {
        val byId = places.associateBy { it.id }
        val located = txs.filter { it.type == TxType.EXPENSE && it.status == TxStatus.CONFIRMED && it.placeId?.let(byId::containsKey) == true }
        val total = located.sumOf { it.amountCents }
        if (total <= 0) return emptyList()
        return located.groupBy { it.placeId }
            .map { (placeId, items) ->
                val cents = items.sumOf { it.amountCents }
                val place = byId.getValue(placeId!!)
                val located = items.filter { it.latitude != null && it.longitude != null && it.amountCents > 0 }
                val weight = located.sumOf { it.amountCents }.toDouble()
                val center = if (weight <= 0) place.point else GeoPoint(
                    located.sumOf { it.latitude!! * it.amountCents } / weight,
                    located.sumOf { it.longitude!! * it.amountCents } / weight,
                )
                PlaceSpend(place, cents, items.size, cents.toFloat() / total, center)
            }
            .sortedByDescending { it.cents }
    }
}
