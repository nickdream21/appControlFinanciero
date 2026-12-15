package app.controlfinanciero.domain

import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.normalizedKey
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.GoalEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.pow
import kotlin.math.roundToLong

/** Un gasto pequeño que se repite: "Bodega · 9 veces", S/ 61.50. */
data class Leak(val label: String, val count: Int, val cents: Long)

data class LeakSummary(val cents: Long, val count: Int, val top: List<Leak>) {
    /** Lo que suma en un año si el mes se repite. */
    val yearCents: Long get() = cents * 12
}

/** Ritmo de gasto de los últimos días frente a lo que queda libre. */
data class Pace(
    val perDayCents: Long,
    /** Día en que lo libre llega a cero si se sigue gastando igual. */
    val runsOut: LocalDate,
    /** Días que faltarían por cubrir entre ese día y el próximo ingreso o fin de mes. */
    val daysShort: Long,
)

data class InstallmentQuote(val monthlyCents: Long, val totalCents: Long, val interestCents: Long)

data class GoalPlan(
    val remainingCents: Long,
    val fraction: Float,
    /** Meses que quedan hasta la fecha de la meta, contando el actual; null sin fecha. */
    val monthsLeft: Int?,
    /** Lo que hay que guardar cada mes para llegar a tiempo; null sin fecha o si ya se llegó. */
    val perMonthCents: Long?,
    val overdue: Boolean,
)

/** Análisis que avisan antes de que falte plata: gastos hormiga, ritmo, cuotas y metas. Lógica pura. */
object Insights {
    /** Hasta este monto un gasto se considera pequeño. */
    const val SMALL_CENTS = 1_500L
    private const val MIN_REPEATS = 3

    /**
     * Gastos hormiga del mes: compras de hasta [SMALL_CENTS] que se repiten al menos tres veces en
     * el mismo comercio o, si no tiene comercio, en la misma categoría.
     */
    fun leaks(
        txs: List<TransactionEntity>,
        categories: List<CategoryEntity>,
        month: YearMonth,
        zone: ZoneId = Dates.zone(),
    ): LeakSummary {
        val from = Dates.startOfDay(month.atDay(1), zone)
        val to = Dates.startOfDay(month.plusMonths(1).atDay(1), zone)
        val names = categories.associate { it.id to it.name }
        val groups = LinkedHashMap<String, MutableList<TransactionEntity>>()
        val labels = HashMap<String, String>()
        for (tx in txs) {
            if (tx.type != TxType.EXPENSE || tx.status != TxStatus.CONFIRMED || Ledger.isAdjustment(tx)) continue
            if (tx.occurredAt < from || tx.occurredAt >= to || tx.amountCents > SMALL_CENTS || tx.installmentPlanId != null) continue
            val merchant = tx.merchant?.trim()?.takeIf { it.isNotEmpty() }
            val key = merchant?.let { "m:" + it.normalizedKey() } ?: "c:${tx.categoryId}"
            groups.getOrPut(key) { mutableListOf() } += tx
            labels.getOrPut(key) { merchant ?: names[tx.categoryId] ?: "Sin categoría" }
        }
        val top = groups.filterValues { it.size >= MIN_REPEATS }
            .map { (key, list) -> Leak(labels.getValue(key), list.size, list.sumOf { it.amountCents }) }
            .sortedByDescending { it.cents }
        return LeakSummary(top.sumOf { it.cents }, top.sumOf { it.count }, top)
    }

    /**
     * Compara el gasto diario de los últimos siete días con lo libre. Devuelve null si a ese ritmo
     * alcanza, o si hay muy pocos gastos para hablar de un ritmo. Solo cuenta lo que sale de
     * cuentas con plata (lo de la tarjeta no baja lo disponible hoy) y deja fuera los pagos fijos,
     * que ya están restados de lo libre.
     */
    fun pace(
        freedom: FreedomSummary,
        accounts: List<AccountEntity>,
        txs: List<TransactionEntity>,
        bills: List<BillEntity>,
        parents: Map<Long, Long>,
        today: LocalDate,
        zone: ZoneId = Dates.zone(),
    ): Pace? {
        if (freedom.freeCents <= 0) return null
        val money = accounts.filter { it.type.holdsMoney }.mapTo(HashSet()) { it.id }
        val fixed = bills.filter { !it.income }.mapNotNullTo(HashSet()) { it.categoryId }
        val from = Dates.startOfDay(today.minusDays(6), zone)
        val to = Dates.startOfDay(today.plusDays(1), zone)
        val recent = txs.filter {
            it.type == TxType.EXPENSE && it.status == TxStatus.CONFIRMED && it.occurredAt >= from && it.occurredAt < to &&
                it.accountId in money && !Ledger.isAdjustment(it) && it.categoryId !in fixed && (it.categoryId?.let(parents::get)) !in fixed
        }
        if (recent.size < 3) return null
        val perDay = recent.sumOf { it.amountCents } / 7
        if (perDay <= 0) return null
        val runsOut = today.plusDays(freedom.freeCents / perDay)
        val daysShort = ChronoUnit.DAYS.between(runsOut, freedom.until)
        // Un día de diferencia es ruido, no un aviso.
        return if (daysShort >= 2) Pace(perDay, runsOut, daysShort) else null
    }

    /**
     * Cuota mensual de una compra de [amountCents] en [count] cuotas con la tasa efectiva anual
     * [teaPercent] (cuotas iguales, sistema francés). Con tasa 0 es la división simple.
     */
    fun installments(amountCents: Long, count: Int, teaPercent: Double): InstallmentQuote {
        val n = count.coerceAtLeast(1)
        if (teaPercent <= 0.0 || n == 1) {
            val monthly = (amountCents + n - 1) / n
            return InstallmentQuote(monthly, amountCents, 0)
        }
        val rate = (1 + teaPercent / 100).pow(1.0 / 12) - 1
        val monthly = (amountCents * rate / (1 - (1 + rate).pow(-n))).roundToLong()
        val total = monthly * n
        return InstallmentQuote(monthly, total, total - amountCents)
    }

    fun goalPlan(goal: GoalEntity, today: LocalDate): GoalPlan {
        val remaining = (goal.targetCents - goal.savedCents).coerceAtLeast(0)
        val fraction = if (goal.targetCents <= 0) 1f else (goal.savedCents.toFloat() / goal.targetCents).coerceIn(0f, 1f)
        val due = goal.dueEpochDay?.let(LocalDate::ofEpochDay)
        val months = due?.let { (ChronoUnit.MONTHS.between(YearMonth.from(today), YearMonth.from(it)).toInt() + 1).coerceAtLeast(1) }
        return GoalPlan(
            remainingCents = remaining,
            fraction = fraction,
            monthsLeft = months,
            perMonthCents = if (months != null && remaining > 0) (remaining + months - 1) / months else null,
            overdue = due != null && due < today && remaining > 0,
        )
    }
}
