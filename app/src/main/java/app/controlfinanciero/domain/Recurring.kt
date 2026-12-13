package app.controlfinanciero.domain

import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.normalizedKey
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** Un cobro que se repite cada mes: suscripción, plan del celular, alquiler. */
data class RecurringCharge(
    val merchant: String,
    val categoryId: Long?,
    /** Monto del último cobro. */
    val cents: Long,
    val times: Int,
    val nextDate: LocalDate,
)

/** Detección de gastos fijos. Lógica pura para poder probarla. */
object Recurring {
    private const val MIN_GAP = 25L
    private const val MAX_GAP = 35L
    private const val STILL_ACTIVE_DAYS = 45L
    private const val AMOUNT_TOLERANCE = 0.2

    /**
     * Un comercio es gasto fijo si se le pagó al menos dos veces, con unos 30 días entre un cobro y
     * el siguiente, por montos parecidos, y el último cobro es reciente. Las cuotas no cuentan:
     * ya tienen su propio calendario.
     */
    fun detect(txs: List<TransactionEntity>, today: LocalDate, zone: ZoneId = Dates.zone()): List<RecurringCharge> =
        txs.asSequence()
            .filter { it.type == TxType.EXPENSE && it.status == TxStatus.CONFIRMED && it.installmentPlanId == null }
            .filter { !it.merchant.isNullOrBlank() }
            .groupBy { it.merchant!!.normalizedKey() }
            .values
            .mapNotNull { charges -> recurring(charges.sortedBy { it.occurredAt }, today, zone) }
            .sortedBy { it.nextDate }

    private fun recurring(charges: List<TransactionEntity>, today: LocalDate, zone: ZoneId): RecurringCharge? {
        if (charges.size < 2) return null
        val recent = charges.takeLast(4)
        val dates = recent.map { Dates.toDate(it.occurredAt, zone) }
        val gaps = dates.zipWithNext { a, b -> b.toEpochDay() - a.toEpochDay() }
        if (gaps.any { it !in MIN_GAP..MAX_GAP }) return null

        val last = recent.last()
        if (recent.any { abs(it.amountCents - last.amountCents) > last.amountCents * AMOUNT_TOLERANCE }) return null
        val lastDate = dates.last()
        if (today.toEpochDay() - lastDate.toEpochDay() > STILL_ACTIVE_DAYS || lastDate.isAfter(today)) return null

        return RecurringCharge(
            merchant = last.merchant!!.trim(),
            categoryId = last.categoryId,
            cents = last.amountCents,
            times = charges.size,
            nextDate = lastDate.plusMonths(1),
        )
    }
}

/** Avisos de presupuesto. */
object Budgets {
    /** Umbral alcanzado: 0 (ninguno), 80 o 100 por ciento del límite. */
    fun level(spentCents: Long, limitCents: Long): Int = when {
        limitCents <= 0 -> 0
        spentCents >= limitCents -> 100
        spentCents * 100 >= limitCents * 80 -> 80
        else -> 0
    }
}
