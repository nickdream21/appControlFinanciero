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
        val key = party?.normalizedKey() ?: return null
        // Quien figura con sus nombres de pago se reconoce siempre, deba o no en este momento:
        // en un pago compartido su parte puede llegar antes de anotar el recibo.
        val seen = key.split(Regex("[^a-z0-9*]+")).filter { it.trimEnd('*').length >= 2 }
        debts.firstOrNull { debt -> aliases(debt.account).any { sameName(it, seen) } }?.let { return it }
        val words = key.split(Regex("[^a-z0-9]+")).filterTo(HashSet()) { it.isNotEmpty() }
        return debts.filter { it.balanceCents > 0 }.firstOrNull { debt ->
            val name = debt.account.name.normalizedKey().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
            name.isNotEmpty() && name.all { it in words }
        }
    }

    /** Nombres de pago de una persona, cada uno como lista de palabras. */
    fun aliases(account: AccountEntity): List<List<String>> =
        account.aliases.orEmpty().split(',', ';', '\n')
            .map { alias -> alias.normalizedKey().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 } }
            .filter { it.isNotEmpty() }

    /** Agrega [name] a los nombres de pago de [account], sin repetirlo. */
    fun withAlias(account: AccountEntity, name: String): AccountEntity {
        val clean = name.trim().trim(',', ';')
        val key = clean.normalizedKey()
        val current = account.aliases.orEmpty().split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.length < 2 || current.any { it.normalizedKey() == key }) return account
        return account.copy(aliases = (current + clean).joinToString(", "))
    }

    /**
     * ¿El nombre del aviso ([seen], con palabras que pueden venir recortadas: "Cr*") es [alias]?
     * Todas las palabras del más corto deben estar en el otro, y hacen falta dos coincidencias
     * salvo que el alias sea de una sola palabra.
     */
    private fun sameName(alias: List<String>, seen: List<String>): Boolean {
        fun matches(word: String, other: String): Boolean {
            val short = word.trimEnd('*')
            return if (word.endsWith("*")) other.startsWith(short) else short == other
        }
        val hits = seen.count { word -> alias.any { matches(word, it) } }
        val needed = minOf(alias.size, seen.size)
        return hits >= needed && (hits >= 2 || alias.size == 1) && hits > 0
    }

    /**
     * Mensaje para cobrar por WhatsApp u otra app. Con [items] (qué se le anotó y cuánto) y
     * [dues] (cuándo vence cada parte en la tarjeta) el mensaje lleva el detalle.
     */
    fun reminderText(
        name: String,
        cents: Long,
        items: List<Pair<String, Long>> = emptyList(),
        dues: List<Pair<LocalDate, Long>> = emptyList(),
    ): String {
        val first = name.trim().substringBefore(' ')
        val detail = items.take(8).joinToString("") { (what, amount) -> "\n• $what: ${Money.format(amount)}" }
        val whenText = if (dues.isEmpty()) "" else
            "\nPara pagar la tarjeta: " + dues.joinToString(", ") { (due, amount) -> "${Money.format(amount)} antes del ${Dates.short(due)}" } + "."
        return "Hola $first, te recuerdo que tienes pendiente ${Money.format(cents)} conmigo.$detail$whenText ¡Gracias!"
    }

    /**
     * Cuánto debe devolver cada persona para cada vencimiento de tarjeta, por lo que se cargó
     * para ella (persona → fechas y montos, en orden).
     */
    fun dues(
        accounts: List<AccountEntity>,
        txs: List<TransactionEntity>,
        balances: Map<Long, Long>,
        today: LocalDate,
        now: Long,
        zone: ZoneId = Dates.zone(),
    ): Map<Long, List<Pair<LocalDate, Long>>> {
        val people = accounts.filter { it.type == AccountType.PERSON }.associate { it.id to (balances[it.id] ?: 0L) }
        val result = HashMap<Long, MutableMap<LocalDate, Long>>()
        for (card in accounts.filter { it.type == AccountType.CREDIT_CARD && !it.archived }) {
            for (payment in CreditCard.payments(card, txs, today, now, owedNow = people, zone = zone)) {
                for ((person, cents) in payment.others) result.getOrPut(person) { sortedMapOf() }.merge(payment.due, cents, Long::plus)
            }
        }
        return result.mapValues { (_, byDate) -> byDate.entries.map { it.key to it.value } }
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
