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
    /** Pagos a la tarjeta captados que aún esperan en "Por revisar": todavía no bajan la deuda. */
    fun pendingPayments(cardId: Long, txs: List<TransactionEntity>): Long =
        txs.filter { it.status == TxStatus.PENDING && it.type == TxType.TRANSFER && it.toAccountId == cardId }.sumOf { it.amountCents }

    /**
     * Un pago de la tarjeta. [others]: lo que cada persona debe devolver de ese pago, porque la
     * compra fue para ella (persona → monto).
     */
    data class Payment(val due: LocalDate, val cents: Long, val others: Map<Long, Long> = emptyMap()) {
        val othersCents: Long get() = others.values.sum().coerceAtMost(cents)
        val ownCents: Long get() = cents - othersCents
    }

    fun paymentSchedule(
        card: AccountEntity,
        txs: List<TransactionEntity>,
        today: LocalDate,
        now: Long,
        count: Int = 6,
        zone: ZoneId = Dates.zone(),
    ): List<Pair<LocalDate, Long>> = payments(card, txs, today, now, count = count, zone = zone).map { it.due to it.cents }

    /**
     * Como [paymentSchedule], pero separa de cada pago lo que cargaste para otras personas
     * ([owedNow]: persona → lo que te debe hoy). Lo cargado a cada una sale de las transferencias
     * de la tarjeta a su cuenta en ese periodo; nunca más de lo que aún le falta devolver, contando
     * las cuotas suyas que todavía no se cargan.
     */
    fun payments(
        card: AccountEntity,
        txs: List<TransactionEntity>,
        today: LocalDate,
        now: Long,
        owedNow: Map<Long, Long> = emptyMap(),
        count: Int = 6,
        zone: ZoneId = Dates.zone(),
    ): List<Payment> {
        val closingDay = card.closingDay ?: 1
        val dueDay = card.dueDay ?: 1
        val status = status(card, txs, today, now, zone)
        val charges = txs.filter { it.accountId == card.id && it.type != TxType.INCOME && it.status == TxStatus.CONFIRMED }

        // Lo que a cada persona le queda por devolver: lo de hoy más lo suyo que aún no se carga.
        // Lo que ya devolvió salda primero lo más antiguo que se le cargó.
        val theirs = charges.filter { it.type == TxType.TRANSFER && it.toAccountId in owedNow }.sortedBy { it.occurredAt }
        val pending = HashMap<TransactionEntity, Long>()
        for ((person, list) in theirs.groupBy { it.toAccountId!! }) {
            val left = (owedNow[person] ?: 0L).coerceAtLeast(0) + list.filter { it.occurredAt > now }.sumOf { it.amountCents }
            var repaid = (list.sumOf { it.amountCents } - left).coerceAtLeast(0)
            for (tx in list) {
                val covered = minOf(tx.amountCents, repaid)
                repaid -= covered
                pending[tx] = tx.amountCents - covered
            }
        }
        fun othersIn(from: Long, until: Long, cap: Long): Map<Long, Long> {
            val result = LinkedHashMap<Long, Long>()
            var room = cap
            for (tx in theirs) {
                if (tx.occurredAt !in from until until) continue
                val part = minOf(pending[tx] ?: 0L, room)
                if (part <= 0) continue
                result.merge(tx.toAccountId!!, part, Long::plus)
                room -= part
            }
            return result
        }

        val result = mutableListOf<Payment>()
        if (status.statementDueCents > 0) {
            val previousStart = cycle(status.cycle.lastClosing, closingDay, dueDay).start
            val others = othersIn(Dates.startOfDay(previousStart, zone), Dates.startOfDay(status.cycle.start, zone), status.statementDueCents)
            result += Payment(status.cycle.dueDate, status.statementDueCents, others)
        }

        // Lo pagado de más sobre el último estado de cuenta ya cubre parte del periodo en curso.
        var credit = (status.statementDueCents + status.currentCycleCents - status.debtCents).coerceAtLeast(0)
        var start = status.cycle.start
        val firstClosingMonth = YearMonth.from(status.cycle.nextClosing)
        for (index in 0 until count) {
            val closing = dayInMonth(firstClosingMonth.plusMonths(index.toLong()), closingDay)
            val from = Dates.startOfDay(start, zone)
            val until = Dates.startOfDay(closing.plusDays(1), zone)
            val total = charges.filter { it.occurredAt in from until until }.sumOf { it.amountCents }
            val owed = (total - credit).coerceAtLeast(0)
            credit = (credit - total).coerceAtLeast(0)
            if (owed > 0) result += Payment(dueFor(closing, dueDay), owed, othersIn(from, until, owed))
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
        plans: List<InstallmentPlanEntity> = emptyList(),
    ): CardStatus {
        val cycle = cycle(today, card.closingDay ?: 1, card.dueDay ?: 1)
        val cycleStart = Dates.startOfDay(cycle.start, zone)

        var balanceNow = card.initialBalanceCents
        var balanceAtClosing = card.initialBalanceCents
        var paidAfterClosing = 0L
        var currentCycle = 0L
        var future = 0L
        // Intereses de cuotas aún no facturadas: el banco no los cuenta en la línea usada hasta facturarlas.
        var unbilledInterest = 0L
        val withInterest = plans.filter { (it.installmentCents ?: 0) > 0 }.associateBy { it.id }

        for (tx in txs) {
            if (tx.status != TxStatus.CONFIRMED) continue
            val delta = when {
                tx.accountId == card.id && tx.type == TxType.INCOME -> tx.amountCents
                tx.accountId == card.id -> -tx.amountCents
                tx.toAccountId == card.id && tx.type == TxType.TRANSFER -> tx.amountCents
                else -> continue
            }
            val plan = tx.installmentPlanId?.let { withInterest[it] }
            if (plan != null && delta < 0 && tx.occurredAt >= cycleStart) {
                val cuota = plan.installmentCents ?: 0
                val capital = plan.totalCents / plan.installments.coerceAtLeast(1)
                if (cuota > capital) unbilledInterest += tx.amountCents * (cuota - capital) / cuota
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
        val available = card.creditLimitCents?.let { (it - debt - future + unbilledInterest).coerceAtMost(it) }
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
            // También lo cargado para otra persona (transferencia a su cuenta): el banco lo cobra igual.
            if (tx.accountId != cardId || tx.type == TxType.INCOME || tx.status != TxStatus.CONFIRMED) continue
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
                // Una cuota repartida con otra persona son dos filas con el mismo número.
                chargedCount = charges.filter { it.occurredAt <= now }.map { it.installmentNumber ?: it.id.toInt() }.distinct().size,
                remainingCents = pending.sumOf { it.amountCents },
                nextChargeDate = pending.minOfOrNull { it.occurredAt }?.let { Dates.toDate(it, zone) },
            )
        }
    }
}

object Installments {
    /** Monto de cada cuota de [plan]: la cuota del banco si se anotó; si no, el total en partes iguales. */
    fun amounts(plan: InstallmentPlanEntity): List<Long> {
        val count = plan.installments.coerceAtLeast(1)
        val fixed = plan.installmentCents?.takeIf { it > 0 } ?: return schedule(plan.totalCents, count, LocalDate.ofEpochDay(plan.firstChargeEpochDay)).map { it.second }
        return List(count) { fixed }
    }

    /** Parte de una cuota de [cuotaCents] que debe devolver la persona para quien se compró. */
    fun owedPart(cuotaCents: Long, plan: InstallmentPlanEntity): Long {
        if (plan.owedByAccountId == null || plan.totalCents <= 0 || plan.owedCents <= 0) return 0
        val owed = plan.owedCents.coerceAtMost(plan.totalCents)
        return (cuotaCents * owed + plan.totalCents / 2) / plan.totalCents
    }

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
