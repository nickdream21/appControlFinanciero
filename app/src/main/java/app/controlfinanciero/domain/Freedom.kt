package app.controlfinanciero.domain

import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.TransactionEntity
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Una resta del desglose: "Claro · vence el 10", S/ 49.90. */
data class FreedomLine(val label: String, val cents: Long)

data class FreedomSummary(
    /** Lo que hay en efectivo, cuentas y billeteras. */
    val availableCents: Long,
    /** Lo que ya está comprometido, en el orden en que se resta. */
    val lines: List<FreedomLine>,
    /** Lo que queda de verdad para gastar; negativo si lo comprometido supera lo disponible. */
    val freeCents: Long,
    /** Día hasta el que debe alcanzar: el próximo ingreso fijo o el primer día del mes que viene. */
    val until: LocalDate,
    /** [until] es la fecha de un ingreso fijo, no el fin de mes. */
    val untilIsIncome: Boolean,
    /** Días que hay que cubrir, contando hoy. */
    val days: Long,
    val perDayCents: Long,
)

/**
 * "Libre para gastar": lo disponible menos lo que ya tiene dueño. Se resta lo apartado, lo que se debe a otras
 * personas, los pagos fijos que faltan este mes (y los que vencen antes del próximo ingreso) y lo
 * que toca pagar de cada tarjeta antes de ese ingreso. Lógica pura.
 */
object Freedom {

    fun compute(
        accounts: List<AccountEntity>,
        txs: List<TransactionEntity>,
        bills: List<BillEntity>,
        parents: Map<Long, Long>,
        today: LocalDate,
        now: Long,
        zone: ZoneId = Dates.zone(),
        /** Lo guardado para metas de ahorro: está en las cuentas pero no es para gastar. */
        goalsCents: Long = 0,
    ): FreedomSummary {
        val active = accounts.filter { !it.archived }
        val balances = Ledger.balances(accounts, txs, now)
        val available = active.filter { it.type.holdsMoney }.sumOf { balances[it.id] ?: 0L }

        val month = YearMonth.from(today)
        val statuses = Bills.statuses(bills, txs, parents, today, zone)
        val income = Bills.nextIncome(statuses, today)
        val until = income ?: month.plusMonths(1).atDay(1)

        val lines = mutableListOf<FreedomLine>()
        for (account in active.filter { it.type.holdsMoney && it.reservedCents > 0 }) {
            // No se puede apartar más de lo que la cuenta tiene.
            val reserved = account.reservedCents.coerceAtMost((balances[account.id] ?: 0L).coerceAtLeast(0))
            if (reserved > 0) lines += FreedomLine("Apartado en ${account.name}", reserved)
        }
        if (goalsCents > 0) lines += FreedomLine("Guardado para tus metas", goalsCents)
        for (person in active.filter { it.type == AccountType.PERSON }) {
            val balance = balances[person.id] ?: 0L
            if (balance < 0) lines += FreedomLine("Le debes a ${person.name}", -balance)
        }

        for (status in statuses) {
            if (status.bill.income || status.paid) continue
            val cents = Bills.share(status.bill) ?: continue
            val whenText = if (status.daysLeft < 0) "venció el ${status.due.dayOfMonth}" else "vence el ${status.due.dayOfMonth}"
            lines += FreedomLine("${status.bill.name} · $whenText", cents)
        }
        // Si el ingreso llega el mes que viene, también lo que vence antes de ese día.
        if (YearMonth.from(until) > month) {
            val nextMonth = month.plusMonths(1)
            for (bill in bills) {
                if (bill.income || bill.paidMonth == nextMonth.toString()) continue
                val due = Bills.dueDate(bill, nextMonth)
                val cents = Bills.share(bill) ?: continue
                if (due.isBefore(until)) lines += FreedomLine("${bill.name} · vence el ${Dates.short(due)}", cents)
            }
        }

        for (card in active.filter { it.type == AccountType.CREDIT_CARD }) {
            for ((due, cents) in CreditCard.paymentSchedule(card, txs, today, now, zone = zone)) {
                if (!due.isBefore(until) && due.isAfter(today)) continue
                lines += FreedomLine("${card.name} · pago del ${Dates.short(due)}", cents)
            }
        }

        val free = available - lines.sumOf { it.cents }
        val days = ChronoUnit.DAYS.between(today, until).coerceAtLeast(1)
        return FreedomSummary(available, lines, free, until, income != null, days, free.coerceAtLeast(0) / days)
    }
}
