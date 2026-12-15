package app.controlfinanciero.domain

import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxType
import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** Categorías en dos niveles: "Servicios" contiene "Internet", "Luz", etc. */
object CategoryTree {
    /** Id de cada subcategoría → id de su categoría principal. */
    fun parents(categories: List<CategoryEntity>): Map<Long, Long> {
        val known = categories.mapTo(HashSet()) { it.id }
        return categories.mapNotNull { c -> c.parentId?.takeIf { it in known }?.let { c.id to it } }.toMap()
    }
}

/** Estado de un pago fijo (o ingreso fijo) en el mes en curso; [paid] en un ingreso es "ya llegó". */
data class BillStatus(val bill: BillEntity, val due: LocalDate, val paid: Boolean, val daysLeft: Long)

/** Pagos fijos de cada mes (internet, celular, una cuota a un familiar). Lógica pura. */
object Bills {
    private val genericWords = setOf("pago", "pagos", "cuota", "cuotas", "mensual", "para", "servicio", "linea", "recibo")

    /** Un día mayor que los del mes (31 en febrero) cae en el último día. */
    fun dueDate(bill: BillEntity, month: YearMonth): LocalDate = month.atDay(bill.dueDay.coerceIn(1, month.lengthOfMonth()))

    /** Lo que le toca al usuario de un pago que se reparte; los céntimos que sobran los pone quien paga. */
    fun share(totalCents: Long, among: Int): Long = if (among <= 1) totalCents else totalCents / among

    /** Parte del usuario en [bill], o null si no tiene monto fijo. */
    fun share(bill: BillEntity): Long? = bill.amountCents?.let { share(it, bill.sharedAmong) }

    /** Pendientes primero, por fecha de vencimiento. */
    fun statuses(
        bills: List<BillEntity>,
        txs: List<TransactionEntity>,
        parents: Map<Long, Long>,
        today: LocalDate,
        zone: ZoneId = Dates.zone(),
    ): List<BillStatus> {
        if (bills.isEmpty()) return emptyList()
        val month = YearMonth.from(today)
        val from = Dates.startOfDay(month.atDay(1), zone)
        val to = Dates.startOfDay(month.plusMonths(1).atDay(1), zone)
        val monthTxs = txs.filter { it.type != TxType.TRANSFER && it.occurredAt >= from && it.occurredAt < to }
        return bills.map { bill ->
            val due = dueDate(bill, month)
            val paid = bill.paidMonth == month.toString() || monthTxs.any { matches(bill, it, parents) }
            BillStatus(bill, due, paid, ChronoUnit.DAYS.between(today, due))
        }.sortedWith(compareBy({ it.paid }, { it.due }))
    }

    /**
     * Pagos de la vuelta del mes que viene que vencen en [withinDays] días o menos. [statuses] solo
     * mira el mes en curso, así que un pago que vence el 1 nunca avisaba con anticipación.
     */
    fun dueEarlyNextMonth(bills: List<BillEntity>, today: LocalDate, withinDays: Long = 3): List<Pair<BillEntity, Long>> {
        val next = YearMonth.from(today).plusMonths(1)
        return bills.filter { !it.income && it.paidMonth != next.toString() }
            .map { it to ChronoUnit.DAYS.between(today, dueDate(it, next)) }
            .filter { (_, days) -> days in 1..withinDays }
    }

    /**
     * Día en que se espera el próximo ingreso fijo: el de este mes si aún no llegó ni se pasó su
     * fecha, o el del mes que viene. Null si no hay ingresos fijos.
     */
    fun nextIncome(statuses: List<BillStatus>, today: LocalDate): LocalDate? =
        statuses.filter { it.bill.income }.minOfOrNull { status ->
            if (!status.paid && !status.due.isBefore(today)) status.due
            else dueDate(status.bill, YearMonth.from(today).plusMonths(1))
        }

    /** ¿Este gasto es el pago de [bill]? Por nombre, por subcategoría o por monto exacto. */
    fun matches(bill: BillEntity, tx: TransactionEntity, parents: Map<Long, Long>): Boolean {
        if (bill.income) return matchesIncome(bill, tx)
        if (tx.type != TxType.EXPENSE) return false
        val text = words(listOfNotNull(tx.merchant, tx.note).joinToString(" "))
        if (words(bill.name).any { it.length >= 4 && it !in genericWords && it in text }) return true
        val sameCategory = bill.categoryId != null && tx.categoryId == bill.categoryId
        // Una subcategoría (Internet, Celular) es lo bastante específica; "Servicios" a secas no.
        if (sameCategory && bill.categoryId in parents) return true
        // Un pago repartido puede estar anotado por el total o solo por la parte propia.
        return bill.amountCents != null && (tx.amountCents == bill.amountCents || tx.amountCents == share(bill)) &&
            (tx.categoryId == null || bill.categoryId == null || sameCategory)
    }

    /**
     * ¿Este ingreso es el ingreso fijo [bill]? Por nombre, por categoría (las de ingreso ya son
     * específicas: "Sueldo") o por un monto parecido en la misma cuenta: el sueldo varía un poco.
     */
    private fun matchesIncome(bill: BillEntity, tx: TransactionEntity): Boolean {
        if (tx.type != TxType.INCOME) return false
        val text = words(listOfNotNull(tx.merchant, tx.note).joinToString(" "))
        if (words(bill.name).any { it.length >= 4 && it !in genericWords && it in text }) return true
        if (bill.categoryId != null && tx.categoryId == bill.categoryId) return true
        val expected = bill.amountCents ?: return false
        val sameAccount = bill.accountId == null || bill.accountId == tx.accountId
        return sameAccount && kotlin.math.abs(tx.amountCents - expected) * 10 <= expected
    }

    private fun words(text: String): Set<String> =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .split(Regex("[^a-z0-9]+"))
            .filterTo(HashSet()) { it.isNotEmpty() }
}
