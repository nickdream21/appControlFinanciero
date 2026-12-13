package app.controlfinanciero.notify

import android.content.Context
import app.controlfinanciero.data.db.AppDatabase
import app.controlfinanciero.domain.Budgets
import app.controlfinanciero.domain.CategoryTree
import app.controlfinanciero.domain.Ledger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Avisa cuando una categoría con presupuesto llega al 80 % o al 100 % de su límite del mes.
 * Cada umbral se avisa una sola vez por categoría y mes.
 */
@Singleton
class BudgetAlerts @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val notifier: Notifier,
) {
    private val prefs get() = context.getSharedPreferences("avisos_presupuesto", Context.MODE_PRIVATE)

    suspend fun check() {
        val budgets = db.budgetDao().getAll()
        if (budgets.isEmpty()) return
        val month = YearMonth.now()
        val categories = db.categoryDao().getAll()
        val spent = Ledger.monthSummary(db.transactionDao().getAll(), month, parents = CategoryTree.parents(categories)).byCategory
        val names = categories.associate { it.id to it.name }

        for (budget in budgets) {
            val used = spent[budget.categoryId] ?: 0L
            val level = Budgets.level(used, budget.limitCents)
            val key = "${budget.categoryId}-$month"
            if (level <= prefs.getInt(key, 0)) continue
            prefs.edit().putInt(key, level).apply()
            notifier.budgetReached(budget.categoryId, names[budget.categoryId] ?: continue, level, used, budget.limitCents)
        }
    }
}
