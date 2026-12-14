package app.controlfinanciero.domain

import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.core.normalizedKey
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.TransactionEntity
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Deuda con una persona: saldo positivo es lo que te debe; negativo, lo que le debes. */
data class PersonDebt(val account: AccountEntity, val balanceCents: Long)

/** Deudas con personas (cuentas de tipo Persona). Lógica pura. */
object People {

    fun debts(accounts: List<AccountEntity>, balances: Map<Long, Long>): List<PersonDebt> =
        accounts.filter { it.type == AccountType.PERSON && !it.archived }
            .map { PersonDebt(it, balances[it.id] ?: 0L) }
            // Primero quien tiene algo pendiente, de mayor a menor.
            .sortedWith(compareBy({ it.balanceCents == 0L }, { -kotlin.math.abs(it.balanceCents) }))

    /**
     * Persona que te debe y cuyo nombre aparece en [party] (quien envía un pago captado): lo que
     * manda es el pago de su deuda, no un ingreso nuevo. "Rosa" coincide con "Rosa Perez Q".
     */
    fun debtorFor(party: String?, debts: List<PersonDebt>): PersonDebt? {
        val words = party?.normalizedKey()?.split(Regex("[^a-z0-9]+"))?.filterTo(HashSet()) { it.isNotEmpty() } ?: return null
        return debts.filter { it.balanceCents > 0 }.firstOrNull { debt ->
            val name = debt.account.name.normalizedKey().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
            name.isNotEmpty() && name.all { it in words }
        }
    }

    /** Mensaje para cobrar por WhatsApp u otra app. */
    fun reminderText(name: String, cents: Long): String {
        val first = name.trim().substringBefore(' ')
        return "Hola $first, te recuerdo que tienes pendiente ${Money.format(cents)} conmigo. ¡Gracias!"
    }

    /**
     * Reparte [othersCents] (lo que pusiste por los demás) entre [others] personas: una parte
     * igual a cada una; los céntimos que sobran van a las primeras.
     */
    fun split(othersCents: Long, others: Int): List<Long> {
        if (others <= 0) return emptyList()
        val base = othersCents / others
        val extra = (othersCents % others).toInt()
        return List(others) { base + if (it < extra) 1 else 0 }
    }
}

/** Algo que hay que pagar pronto. [date] es null en las deudas con personas, que no tienen fecha. */
data class UpcomingPayment(val date: LocalDate?, val label: String, val detail: String, val cents: Long?, val overdue: Boolean = false)

/** "Lo que viene": pagos fijos, tarjeta y deudas con personas en una sola lista por fecha. */
object Upcoming {

    fun within(
        accounts: List<AccountEntity>,
        txs: List<TransactionEntity>,
        bills: List<BillEntity>,
        parents: Map<Long, Long>,
        today: LocalDate,
        now: Long,
        days: Long = 30,
        zone: ZoneId = Dates.zone(),
    ): List<UpcomingPayment> {
        val limit = today.plusDays(days)
        val month = YearMonth.from(today)
        val result = mutableListOf<UpcomingPayment>()

        for (status in Bills.statuses(bills, txs, parents, today, zone)) {
            if (status.bill.income || status.paid) continue
            result += UpcomingPayment(status.due, status.bill.name, "Pago fijo", Bills.share(status.bill), overdue = status.daysLeft < 0)
        }
        // La vuelta siguiente de cada pago fijo, si cae dentro del plazo.
        for (bill in bills) {
            if (bill.income) continue
            val next = Bills.dueDate(bill, month.plusMonths(1))
            if (!next.isAfter(limit) && bill.paidMonth != month.plusMonths(1).toString()) {
                result += UpcomingPayment(next, bill.name, "Pago fijo", Bills.share(bill))
            }
        }

        val active = accounts.filter { !it.archived }
        for (card in active.filter { it.type == AccountType.CREDIT_CARD }) {
            for ((due, cents) in CreditCard.paymentSchedule(card, txs, today, now, zone = zone)) {
                if (due.isAfter(limit)) continue
                result += UpcomingPayment(due, card.name, "Tarjeta de crédito", cents, overdue = due.isBefore(today))
            }
        }

        val dated = result.sortedBy { it.date }
        val balances = Ledger.balances(accounts, txs, now)
        val owed = People.debts(accounts, balances).filter { it.balanceCents < 0 }
            .map { UpcomingPayment(null, it.account.name, "Le debes · sin fecha", -it.balanceCents) }
        return dated + owed
    }
}
