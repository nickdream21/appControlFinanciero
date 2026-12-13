package app.controlfinanciero

import app.controlfinanciero.data.db.PlaceEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TripEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.DetectedTrip
import app.controlfinanciero.domain.GeoPoint
import app.controlfinanciero.domain.LocatedSpend
import app.controlfinanciero.domain.Trips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TripsTest {
    private val lima = GeoPoint(-12.0464, -77.0428)
    private val miraflores = GeoPoint(-12.1211, -77.0297)
    private val cusco = GeoPoint(-13.5320, -71.9675)
    private val arequipa = GeoPoint(-16.4090, -71.5375)

    private fun day(month: Int, dayOfMonth: Int) = LocalDate.of(2026, month, dayOfMonth).toEpochDay()

    @Test fun haversineDistance() {
        assertEquals(573.0, lima.distanceKmTo(cusco), 8.0)   // Lima–Cusco en línea recta
        assertEquals(8.4, lima.distanceKmTo(miraflores), 0.5)
        assertEquals(0.0, lima.distanceKmTo(lima), 0.0001)
    }

    @Test fun spendingNearHomeIsNotATrip() {
        val spends = listOf(LocatedSpend(day(8, 1), lima, "Lima", 5000), LocatedSpend(day(8, 2), miraflores, "Lima", 9000))
        assertTrue(Trips.detect(spends, home = lima).isEmpty())
    }

    @Test fun groupsAwayDaysAndNamesByTopCity() {
        val spends = listOf(
            LocatedSpend(day(8, 10), lima, "Lima", 99999),
            LocatedSpend(day(8, 12), cusco, "Cusco", 20000),
            LocatedSpend(day(8, 13), cusco, "Cusco", 30000),
            LocatedSpend(day(8, 16), cusco, "Urubamba", 10000),   // hueco de 2 días: sigue siendo el mismo viaje
            LocatedSpend(day(8, 25), lima, "Lima", 4000),
        )
        assertEquals(listOf(DetectedTrip("Cusco", day(8, 12), day(8, 16))), Trips.detect(spends, home = lima))
    }

    @Test fun longGapSplitsTrips() {
        val spends = listOf(
            LocatedSpend(day(8, 12), cusco, "Cusco", 20000),
            LocatedSpend(day(8, 16), arequipa, "Arequipa", 5000),   // 3 días sin gastos fuera: otro viaje
        )
        val trips = Trips.detect(spends, home = lima)
        assertEquals(listOf("Cusco", "Arequipa"), trips.map { it.name })
    }

    @Test fun editedOrDismissedRangesAreNotRedetected() {
        val spends = listOf(LocatedSpend(day(8, 12), cusco, "Cusco", 20000), LocatedSpend(day(9, 3), arequipa, null, 5000))
        val trips = Trips.detect(spends, home = lima, blocked = listOf(day(8, 10)..day(8, 14)))
        assertEquals(listOf(DetectedTrip("Viaje", day(9, 3), day(9, 3))), trips)
    }

    @Test fun summaryCountsExpensesInRangeExceptExcluded() {
        val zone = ZoneId.of("America/Lima")
        fun at(month: Int, dayOfMonth: Int) = LocalDate.of(2026, month, dayOfMonth).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        fun tx(month: Int, dayOfMonth: Int, cents: Long) =
            TransactionEntity(amountCents = cents, type = TxType.EXPENSE, occurredAt = at(month, dayOfMonth), accountId = 1)
        val trip = TripEntity(id = 1, name = "Cusco", startEpochDay = day(8, 12), endEpochDay = day(8, 16))
        val txs = listOf(
            tx(8, 11, 1000),                                   // antes del viaje
            tx(8, 12, 20000),
            tx(8, 14, 30000),                                  // sin ubicación, pero dentro de las fechas
            tx(8, 15, 7000).copy(tripExcluded = true),         // el usuario lo sacó
            tx(8, 15, 8000).copy(status = TxStatus.PENDING),   // sin confirmar
            tx(8, 16, 500).copy(type = TxType.INCOME),         // no es gasto
        )
        val summary = Trips.summary(trip, txs, zone)
        assertEquals(50000L, summary.totalCents)
        assertEquals(5, summary.days)
        assertEquals(10000L, summary.perDayCents)

        assertEquals(trip, Trips.tripOn(day(8, 14), listOf(trip)))
        assertNull(Trips.tripOn(day(8, 17), listOf(trip)))
        assertNull(Trips.tripOn(day(8, 14), listOf(trip.copy(dismissed = true))))
    }

    @Test fun spendByPlace() {
        val places = listOf(PlaceEntity(1, "Miraflores", "Lima", null, null, -12.12, -77.03), PlaceEntity(2, "Cusco", "Cusco", null, null, -13.53, -71.97))
        fun tx(place: Long?, cents: Long) = TransactionEntity(amountCents = cents, type = TxType.EXPENSE, occurredAt = 0, accountId = 1, placeId = place)
        val result = Trips.byPlace(listOf(tx(1, 1000), tx(2, 6000), tx(1, 3000), tx(null, 9999), tx(7, 5)), places)
        assertEquals(listOf("Cusco" to 6000L, "Miraflores" to 4000L), result.map { it.place.name to it.cents })
        assertEquals(2, result[1].count)
        assertEquals(0.6f, result[0].fraction, 0.0001f)
    }
}
