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

/** Estado de un pago fijo en el mes en curso. */
data class BillStatus(val bill: BillEntity, val due: LocalDate, val paid: Boolean, val daysLeft: Long)

/** Pagos fijos de cada mes (internet, celular, una cuota a un familiar). Lógica pura. */
object Bills {
    private val genericWords = setOf("pago", "pagos", "cuota", "cuotas", "mensual", "para", "servicio", "linea", "recibo")

    /** Un día mayor que los del mes (31 en febrero) cae en el último día. */
    fun dueDate(bill: BillEntity, month: YearMonth): LocalDate = month.atDay(bill.dueDay.coerceIn(1, month.lengthOfMonth()))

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
        val monthTxs = txs.filter { it.type == TxType.EXPENSE && it.occurredAt >= from && it.occurredAt < to }
        return bills.map { bill ->
            val due = dueDate(bill, month)
            val paid = bill.paidMonth == month.toString() || monthTxs.any { matches(bill, it, parents) }
            BillStatus(bill, due, paid, ChronoUnit.DAYS.between(today, due))
        }.sortedWith(compareBy({ it.paid }, { it.due }))
    }

    /** ¿Este gasto es el pago de [bill]? Por nombre, por subcategoría o por monto exacto. */
    fun matches(bill: BillEntity, tx: TransactionEntity, parents: Map<Long, Long>): Boolean {
        val text = words(listOfNotNull(tx.merchant, tx.note).joinToString(" "))
        if (words(bill.name).any { it.length >= 4 && it !in genericWords && it in text }) return true
        val sameCategory = bill.categoryId != null && tx.categoryId == bill.categoryId
        // Una subcategoría (Internet, Celular) es lo bastante específica; "Servicios" a secas no.
        if (sameCategory && bill.categoryId in parents) return true
        return bill.amountCents != null && tx.amountCents == bill.amountCents &&
            (tx.categoryId == null || bill.categoryId == null || sameCategory)
    }

    private fun words(text: String): Set<String> =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .split(Regex("[^a-z0-9]+"))
            .filterTo(HashSet()) { it.isNotEmpty() }
}
