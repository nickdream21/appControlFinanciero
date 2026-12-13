package app.controlfinanciero.domain

import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.InstallmentPlanEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Fechas del ciclo de facturación vigente de una tarjeta. */
data class BillingCycle(
    /** Último cierre ya ocurrido (anterior a hoy). */
    val lastClosing: LocalDate,
    /** Primer día del periodo en curso. */
    val start: LocalDate,
    /** Próximo cierre (hoy o posterior). */
    val nextClosing: LocalDate,
    /** Vencimiento del estado de cuenta que cerró en [lastClosing]. */
    val dueDate: LocalDate,
)

data class CardStatus(
    val cycle: BillingCycle,
    /** Todo lo que se debe hoy. */
    val debtCents: Long,
    /** Consumos del periodo en curso, aún sin facturar. */
    val currentCycleCents: Long,
    /** Lo que falta pagar del último estado de cuenta. */
    val statementDueCents: Long,
    /** Cuotas ya comprometidas que aún no se cargan. */
    val futureInstallmentsCents: Long,
    /** Línea disponible, o null si la tarjeta no tiene línea registrada. */
    val availableCents: Long?,
)

data class PlanProgress(
    val plan: InstallmentPlanEntity,
    val chargedCount: Int,
    val remainingCents: Long,
    val nextChargeDate: LocalDate?,
)

object CreditCard {

    private fun dayInMonth(month: YearMonth, day: Int): LocalDate =
        month.atDay(day.coerceIn(1, month.lengthOfMonth()))

    fun cycle(today: LocalDate, closingDay: Int, dueDay: Int): BillingCycle {
        val thisMonth = YearMonth.from(today)
        val closingThisMonth = dayInMonth(thisMonth, closingDay)
        val nextClosingMonth = if (today.isAfter(closingThisMonth)) thisMonth.plusMonths(1) else thisMonth
        val nextClosing = dayInMonth(nextClosingMonth, closingDay)
        val lastClosing = dayInMonth(nextClosingMonth.minusMonths(1), closingDay)

        return BillingCycle(lastClosing, lastClosing.plusDays(1), nextClosing, dueFor(lastClosing, dueDay))
    }

    /** Vencimiento del estado de cuenta que cierra en [closing]: el primer día de pago posterior. */
    fun dueFor(closing: LocalDate, dueDay: Int): LocalDate {
        val closingMonth = YearMonth.from(closing)
        val dueSameMonth = dayInMonth(closingMonth, dueDay)
        return if (dueSameMonth.isAfter(closing)) dueSameMonth else dayInMonth(closingMonth.plusMonths(1), dueDay)
    }

    /**
     * Cuánto habrá que pagar en cada vencimiento: lo pendiente del último estado de cuenta y luego,
     * por cada cierre que viene, los consumos y cuotas que caen en ese periodo.
     */
    fun paymentSchedule(
        card: AccountEntity,
        txs: List<TransactionEntity>,
        today: LocalDate,
        now: Long,
        count: Int = 6,
        zone: ZoneId = Dates.zone(),
    ): List<Pair<LocalDate, Long>> {
        val closingDay = card.closingDay ?: 1
        val dueDay = card.dueDay ?: 1
        val status = status(card, txs, today, now, zone)
        val result = mutableListOf<Pair<LocalDate, Long>>()
        if (status.statementDueCents > 0) result += status.cycle.dueDate to status.statementDueCents

        // Lo pagado de más sobre el último estado de cuenta ya cubre parte del periodo en curso.
        var credit = (status.statementDueCents + status.currentCycleCents - status.debtCents).coerceAtLeast(0)
        val charges = txs.filter { it.accountId == card.id && it.type != TxType.INCOME && it.status == TxStatus.CONFIRMED }
        var start = status.cycle.start
        val firstClosingMonth = YearMonth.from(status.cycle.nextClosing)
        for (index in 0 until count) {
            val closing = dayInMonth(firstClosingMonth.plusMonths(index.toLong()), closingDay)
            val from = Dates.startOfDay(start, zone)
            val until = Dates.startOfDay(closing.plusDays(1), zone)
            val total = charges.filter { it.occurredAt in from until until }.sumOf { it.amountCents }
            val owed = (total - credit).coerceAtLeast(0)
            credit = (credit - total).coerceAtLeast(0)
            if (owed > 0) result += dueFor(closing, dueDay) to owed
            start = closing.plusDays(1)
        }
        return result
    }

    fun status(
        card: AccountEntity,
        txs: List<TransactionEntity>,
        today: LocalDate,
        now: Long,
        zone: ZoneId = Dates.zone(),
    ): CardStatus {
        val cycle = cycle(today, card.closingDay ?: 1, card.dueDay ?: 1)
        val cycleStart = Dates.startOfDay(cycle.start, zone)

        var balanceNow = card.initialBalanceCents
        var balanceAtClosing = card.initialBalanceCents
        var paidAfterClosing = 0L
        var currentCycle = 0L
        var future = 0L

        for (tx in txs) {
            if (tx.status != TxStatus.CONFIRMED) continue
            val delta = when {
                tx.accountId == card.id && tx.type == TxType.INCOME -> tx.amountCents
                tx.accountId == card.id -> -tx.amountCents
                tx.toAccountId == card.id && tx.type == TxType.TRANSFER -> tx.amountCents
                else -> continue
            }
            if (tx.occurredAt > now) {
                if (delta < 0) future += -delta
                continue
            }
            balanceNow += delta
            if (tx.occurredAt < cycleStart) {
                balanceAtClosing += delta
            } else if (delta > 0) {
                paidAfterClosing += delta
            } else {
                currentCycle += -delta
            }
        }

        val debt = (-balanceNow).coerceAtLeast(0)
        val statementDue = (-balanceAtClosing - paidAfterClosing).coerceAtLeast(0)
        val available = card.creditLimitCents?.let { it - debt - future }
        return CardStatus(cycle, debt, currentCycle, statementDue, future, available)
    }

    /** Cargos futuros de la tarjeta por mes, para los próximos [months] meses a partir del actual. */
    fun projection(
        cardId: Long,
        txs: List<TransactionEntity>,
        now: Long,
        months: Int = 6,
        zone: ZoneId = Dates.zone(),
    ): List<Pair<YearMonth, Long>> {
        val first = Dates.monthOf(now, zone)
        val totals = LongArray(months)
        for (tx in txs) {
            if (tx.accountId != cardId || tx.type != TxType.EXPENSE || tx.status != TxStatus.CONFIRMED) continue
            if (tx.occurredAt <= now) continue
            val month = Dates.monthOf(tx.occurredAt, zone)
            val index = (month.year - first.year) * 12 + (month.monthValue - first.monthValue)
            if (index in 0 until months) totals[index] += tx.amountCents
        }
        return List(months) { first.plusMonths(it.toLong()) to totals[it] }
    }

    fun planProgress(
        plans: List<InstallmentPlanEntity>,
        txs: List<TransactionEntity>,
        now: Long,
        zone: ZoneId = Dates.zone(),
    ): List<PlanProgress> {
        val byPlan = txs.filter { it.installmentPlanId != null }.groupBy { it.installmentPlanId }
        return plans.map { plan ->
            val charges = byPlan[plan.id].orEmpty()
            val pending = charges.filter { it.occurredAt > now }
            PlanProgress(
                plan = plan,
                chargedCount = charges.size - pending.size,
                remainingCents = pending.sumOf { it.amountCents },
                nextChargeDate = pending.minOfOrNull { it.occurredAt }?.let { Dates.toDate(it, zone) },
            )
        }
    }
}

object Installments {
    /**
     * Reparte [totalCents] en [count] cuotas mensuales desde [firstDate]. Los céntimos que sobran de
     * la división se suman a las primeras cuotas para que el total sea exacto.
     */
    fun schedule(totalCents: Long, count: Int, firstDate: LocalDate): List<Pair<LocalDate, Long>> {
        require(count >= 1) { "Se necesita al menos una cuota" }
        val base = totalCents / count
        val remainder = (totalCents % count).toInt()
        return List(count) { index ->
            firstDate.plusMonths(index.toLong()) to base + if (index < remainder) 1 else 0
        }
    }
}
