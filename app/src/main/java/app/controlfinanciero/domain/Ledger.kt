package app.controlfinanciero.domain

import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import java.time.YearMonth
import java.time.ZoneId

/** Movimiento junto con los datos que la interfaz necesita para mostrarlo. */
data class TxRow(
    val tx: TransactionEntity,
    val category: CategoryEntity?,
    val account: AccountEntity?,
    val toAccount: AccountEntity?,
) {
    val title: String
        get() = tx.merchant?.takeIf { it.isNotBlank() }?.let { name ->
            // Un aviso que solo trae un número enmascarado ("*** 271"): se dice por dónde fue y a qué número.
            val digits = name.filter(Char::isDigit)
            if (name.count(Char::isLetter) >= 2 || digits.isEmpty() || tx.type == TxType.TRANSFER) name
            else "${tx.channel ?: "Pago"} ${if (tx.type == TxType.INCOME) "de" else "a"} ••• ${digits.takeLast(3)}"
        }
            ?: when (tx.type) {
                TxType.TRANSFER -> if (toAccount?.type == AccountType.CREDIT_CARD) "Pago de tarjeta" else "Transferencia"
                else -> category?.name ?: if (tx.type == TxType.INCOME) "Ingreso" else "Gasto"
            }
}

data class CategorySpend(val category: CategoryEntity?, val cents: Long, val fraction: Float)

data class MonthSummary(
    val incomeCents: Long,
    val expenseCents: Long,
    /** Total por id de categoría; la clave null agrupa lo que no tiene categoría. */
    val byCategory: Map<Long?, Long>,
)

/** Cálculos puros sobre la lista de movimientos. Solo cuentan los confirmados. */
object Ledger {

    fun rows(
        txs: List<TransactionEntity>,
        categories: List<CategoryEntity>,
        accounts: List<AccountEntity>,
    ): List<TxRow> {
        val categoryById = categories.associateBy { it.id }
        val accountById = accounts.associateBy { it.id }
        return txs.map { tx ->
            TxRow(tx, tx.categoryId?.let(categoryById::get), accountById[tx.accountId], tx.toAccountId?.let(accountById::get))
        }
    }

    /** Saldo de cada cuenta hasta [until] inclusive. En tarjetas de crédito el saldo negativo es deuda. */
    /**
     * Saldo de partida que hace que la cuenta muestre hoy [realCents], dado que con el saldo de
     * partida [initialCents] muestra [shownCents]. Así se cuadra con el banco sin inventar un
     * ingreso ni un gasto.
     */
    fun initialToMatch(initialCents: Long, shownCents: Long, realCents: Long): Long = initialCents + (realCents - shownCents)

    /**
     * Cuentas de efectivo que nunca se usaron (saldo de partida cero y ningún movimiento): no hace
     * falta ofrecerlas al registrar. Si es la única cuenta con plata, se conserva.
     */
    fun unusedCash(accounts: List<AccountEntity>, txs: List<TransactionEntity>): Set<Long> {
        val money = accounts.filter { !it.archived && it.type.holdsMoney }
        val used = HashSet<Long>()
        for (tx in txs) {
            used += tx.accountId
            tx.toAccountId?.let(used::add)
        }
        val unused = money.filter { it.type == AccountType.CASH && it.initialBalanceCents == 0L && it.id !in used }.mapTo(HashSet()) { it.id }
        return if (unused.size == money.size) emptySet() else unused
    }

    fun balances(accounts: List<AccountEntity>, txs: List<TransactionEntity>, until: Long): Map<Long, Long> {
        val result = accounts.associate { it.id to it.initialBalanceCents }.toMutableMap()
        for (tx in txs) {
            if (tx.status != TxStatus.CONFIRMED || tx.occurredAt > until) continue
            when (tx.type) {
                TxType.INCOME -> result.computeIfPresent(tx.accountId) { _, v -> v + tx.amountCents }
                TxType.EXPENSE -> result.computeIfPresent(tx.accountId) { _, v -> v - tx.amountCents }
                TxType.TRANSFER -> {
                    result.computeIfPresent(tx.accountId) { _, v -> v - tx.amountCents }
                    tx.toAccountId?.let { to -> result.computeIfPresent(to) { _, v -> v + tx.amountCents } }
                }
            }
        }
        return result
    }

    /**
     * Ingresos y gastos de un mes. Las transferencias no cuentan: el pago de la tarjeta no es un
     * gasto nuevo, los consumos ya se contaron el mes en que se hicieron.
     */
    fun monthSummary(
        txs: List<TransactionEntity>,
        month: YearMonth,
        kind: TxType = TxType.EXPENSE,
        zone: ZoneId = Dates.zone(),
        /** Subcategoría → categoría principal: lo gastado en "Internet" suma a "Servicios". */
        parents: Map<Long, Long> = emptyMap(),
    ): MonthSummary {
        val from = Dates.startOfDay(month.atDay(1), zone)
        val to = Dates.startOfDay(month.plusMonths(1).atDay(1), zone)
        var income = 0L
        var expense = 0L
        val byCategory = HashMap<Long?, Long>()
        for (tx in txs) {
            if (tx.status != TxStatus.CONFIRMED || tx.occurredAt < from || tx.occurredAt >= to) continue
            if (isAdjustment(tx)) continue
            when (tx.type) {
                TxType.INCOME -> income += tx.amountCents
                TxType.EXPENSE -> expense += tx.amountCents
                TxType.TRANSFER -> continue
            }
            if (tx.type == kind) byCategory.merge(tx.categoryId?.let { parents[it] ?: it }, tx.amountCents, Long::plus)
        }
        return MonthSummary(income, expense, byCategory)
    }

    /**
     * Corrección de saldo hecha al cuadrar con el banco: mueve el saldo de la cuenta, pero no es
     * plata que se ganó ni se gastó, así que no entra en los totales del mes ni en los consejos.
     */
    fun isAdjustment(tx: TransactionEntity): Boolean =
        tx.type != TxType.TRANSFER && tx.categoryId == null && tx.merchant == ADJUSTMENT

    const val ADJUSTMENT = "Ajuste de saldo"

    /** Categorías ordenadas de mayor a menor gasto, con su proporción del total. */
    fun categoryBreakdown(summary: MonthSummary, categories: List<CategoryEntity>): List<CategorySpend> {
        val total = summary.byCategory.values.sum()
        if (total <= 0) return emptyList()
        val byId = categories.associateBy { it.id }
        return summary.byCategory.entries
            .filter { it.value > 0 }
            .sortedByDescending { it.value }
            .map { (id, cents) -> CategorySpend(id?.let(byId::get), cents, cents.toFloat() / total) }
    }
}
