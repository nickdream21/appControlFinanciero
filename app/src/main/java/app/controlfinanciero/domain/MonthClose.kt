package app.controlfinanciero.domain

import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import java.time.YearMonth
import java.time.ZoneId

enum class ReportStyle { TITLE, SECTION, ROW, NOTE }

/** Una línea del cierre: texto a la izquierda y, si aplica, monto a la derecha. */
data class ReportLine(val style: ReportStyle, val left: String, val right: String = "")

data class MonthClose(
    val month: YearMonth,
    val incomeCents: Long,
    val expenseCents: Long,
    val previousExpenseCents: Long,
    /** Plata en efectivo, cuentas y billeteras al terminar el mes. */
    val moneyCents: Long,
    val cardDebtCents: Long,
    val owedToMeCents: Long,
    val iOweCents: Long,
    val categories: List<Pair<String, Long>>,
    val biggest: List<Pair<String, Long>>,
    val leaks: LeakSummary,
) {
    val savedCents: Long get() = incomeCents - expenseCents

    /** El cierre como texto, listo para dibujarse en una página. */
    fun lines(): List<ReportLine> = buildList {
        add(ReportLine(ReportStyle.TITLE, "Cierre de ${Dates.monthLabel(month).lowercase(Dates.locale)}"))

        add(ReportLine(ReportStyle.SECTION, "Resumen"))
        add(ReportLine(ReportStyle.ROW, "Ingresos", Money.format(incomeCents)))
        add(ReportLine(ReportStyle.ROW, "Gastos", Money.format(expenseCents)))
        add(ReportLine(ReportStyle.ROW, if (savedCents >= 0) "Te quedó" else "Gastaste de más", Money.format(kotlin.math.abs(savedCents))))
        if (previousExpenseCents > 0) {
            val diff = expenseCents - previousExpenseCents
            val text = when {
                diff > 0 -> "Gastaste ${Money.format(diff)} más que el mes anterior."
                diff < 0 -> "Gastaste ${Money.format(-diff)} menos que el mes anterior."
                else -> "Gastaste lo mismo que el mes anterior."
            }
            add(ReportLine(ReportStyle.NOTE, text))
        }

        add(ReportLine(ReportStyle.SECTION, "Cómo terminaste el mes"))
        add(ReportLine(ReportStyle.ROW, "Plata en cuentas y efectivo", Money.format(moneyCents)))
        if (cardDebtCents > 0) add(ReportLine(ReportStyle.ROW, "Deuda en tarjetas", Money.format(cardDebtCents)))
        if (owedToMeCents > 0) add(ReportLine(ReportStyle.ROW, "Te deben", Money.format(owedToMeCents)))
        if (iOweCents > 0) add(ReportLine(ReportStyle.ROW, "Debes a otras personas", Money.format(iOweCents)))

        if (categories.isNotEmpty()) {
            add(ReportLine(ReportStyle.SECTION, "En qué se fue"))
            for ((name, cents) in categories) {
                val share = if (expenseCents > 0) " · ${cents * 100 / expenseCents}%" else ""
                add(ReportLine(ReportStyle.ROW, name + share, Money.format(cents)))
            }
        }
        if (biggest.isNotEmpty()) {
            add(ReportLine(ReportStyle.SECTION, "Los gastos más grandes"))
            for ((label, cents) in biggest) add(ReportLine(ReportStyle.ROW, label, Money.format(cents)))
        }
        if (leaks.cents > 0) {
            add(ReportLine(ReportStyle.SECTION, "Gastos hormiga"))
            add(ReportLine(ReportStyle.NOTE, "${leaks.count} compras pequeñas que se repiten sumaron ${Money.format(leaks.cents)}. En un año serían ${Money.format(leaks.yearCents)}."))
            for (leak in leaks.top.take(5)) add(ReportLine(ReportStyle.ROW, "${leak.label} · ${leak.count} veces", Money.format(leak.cents)))
        }
    }

    companion object {
        fun build(
            month: YearMonth,
            accounts: List<AccountEntity>,
            categories: List<CategoryEntity>,
            txs: List<TransactionEntity>,
            zone: ZoneId = Dates.zone(),
        ): MonthClose {
            val parents = CategoryTree.parents(categories)
            val summary = Ledger.monthSummary(txs, month, zone = zone, parents = parents)
            val previous = Ledger.monthSummary(txs, month.minusMonths(1), zone = zone, parents = parents)
            val end = Dates.startOfDay(month.plusMonths(1).atDay(1), zone) - 1
            val balances = Ledger.balances(accounts, txs, end)
            val active = accounts.filter { !it.archived }
            fun total(filter: (AccountEntity) -> Boolean, pick: (Long) -> Long) = active.filter(filter).sumOf { pick(balances[it.id] ?: 0L) }

            val from = Dates.startOfDay(month.atDay(1), zone)
            val names = categories.associate { it.id to it.name }
            val biggest = txs.asSequence()
                .filter { it.type == TxType.EXPENSE && it.status == TxStatus.CONFIRMED && it.occurredAt in from..end && !Ledger.isAdjustment(it) }
                .sortedByDescending { it.amountCents }
                .take(5)
                .map { tx ->
                    val what = tx.merchant?.takeIf { it.isNotBlank() } ?: names[tx.categoryId] ?: "Sin categoría"
                    "$what · ${Dates.short(Dates.toDate(tx.occurredAt, zone))}" to tx.amountCents
                }
                .toList()

            return MonthClose(
                month = month,
                incomeCents = summary.incomeCents,
                expenseCents = summary.expenseCents,
                previousExpenseCents = previous.expenseCents,
                moneyCents = total({ it.type.holdsMoney }) { it },
                cardDebtCents = total({ it.type == AccountType.CREDIT_CARD }) { (-it).coerceAtLeast(0) },
                owedToMeCents = total({ it.type == AccountType.PERSON }) { it.coerceAtLeast(0) },
                iOweCents = total({ it.type == AccountType.PERSON }) { (-it).coerceAtLeast(0) },
                // Las ocho mayores y una fila "Otros" con el resto, para que la lista sume el total.
                categories = Ledger.categoryBreakdown(summary, categories).let { all ->
                    val top = all.take(8).map { (it.category?.name ?: "Sin categoría") to it.cents }
                    val rest = all.drop(8).sumOf { it.cents }
                    if (rest > 0) top + ("Otros" to rest) else top
                },
                biggest = biggest,
                leaks = Insights.leaks(txs, categories, month, zone),
            )
        }
    }
}
