package app.controlfinanciero

import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.Budgets
import app.controlfinanciero.domain.Recurring
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RecurringTest {
    private val today = LocalDate.of(2026, 12, 12)

    private fun charge(merchant: String, date: LocalDate, cents: Long, planId: Long? = null) = TransactionEntity(
        amountCents = cents,
        type = TxType.EXPENSE,
        occurredAt = Dates.noon(date),
        accountId = 1,
        merchant = merchant,
        installmentPlanId = planId,
    )

    @Test fun monthlyChargeIsDetectedWithNextDate() {
        val txs = listOf(
            charge("Musica Plus", LocalDate.of(2026, 10, 27), 2380),
            charge("musica plus", LocalDate.of(2026, 11, 27), 2380),
        )
        val found = Recurring.detect(txs, today).single()
        assertEquals(2380L, found.cents)
        assertEquals(LocalDate.of(2026, 12, 27), found.nextDate)
        assertEquals(2, found.times)
    }

    @Test fun frequentShoppingIsNotAFixedExpense() {
        val txs = listOf(
            charge("Mercado", LocalDate.of(2026, 11, 28), 12940),
            charge("Mercado", LocalDate.of(2026, 12, 5), 4790),
            charge("Mercado", LocalDate.of(2026, 12, 10), 2320),
        )
        assertTrue(Recurring.detect(txs, today).isEmpty())
    }

    @Test fun singleChargeCancelledOrInstallmentsDoNotCount() {
        val once = listOf(charge("Nube", LocalDate.of(2026, 11, 28), 2062))
        val cancelled = listOf(
            charge("Gimnasio", LocalDate.of(2026, 7, 1), 9000),
            charge("Gimnasio", LocalDate.of(2026, 8, 1), 9000),
        )
        val installments = listOf(
            charge("Tienda", LocalDate.of(2026, 10, 12), 50000, planId = 3),
            charge("Tienda", LocalDate.of(2026, 11, 12), 50000, planId = 3),
        )
        assertTrue(Recurring.detect(once + cancelled + installments, today).isEmpty())
    }

    @Test fun budgetLevels() {
        assertEquals(0, Budgets.level(7_999, 10_000))
        assertEquals(80, Budgets.level(8_000, 10_000))
        assertEquals(100, Budgets.level(10_000, 10_000))
        assertEquals(0, Budgets.level(500, 0))
    }
}
