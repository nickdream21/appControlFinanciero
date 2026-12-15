package app.controlfinanciero.notify

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.controlfinanciero.capture.CaptureHealth
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.data.AppSettings
import app.controlfinanciero.domain.AdviceInput
import app.controlfinanciero.domain.Advisor
import app.controlfinanciero.domain.Bills
import app.controlfinanciero.domain.CategoryTree
import app.controlfinanciero.domain.Ledger
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.YearMonth
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.AppDatabase
import app.controlfinanciero.domain.CreditCard
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/** Revisa una vez al día si el pago de alguna tarjeta vence en 3 días, mañana u hoy. */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun database(): AppDatabase
        fun settings(): SettingsStore
        fun notifier(): Notifier
        fun budgetAlerts(): BudgetAlerts
    }

    /** Una vez por semana, el domingo: cuánto se gastó en los últimos 7 días y en qué. */
    private suspend fun weeklySummary(db: AppDatabase, notifier: Notifier, settings: AppSettings) {
        val today = LocalDate.now()
        if (today.dayOfWeek != DayOfWeek.SUNDAY) return
        val prefs = applicationContext.getSharedPreferences("resumen_semanal", Context.MODE_PRIVATE)
        if (prefs.getLong("ultimo", 0) == today.toEpochDay()) return

        val from = Dates.startOfDay(today.minusDays(6))
        val week = db.transactionDao().getAll().filter {
            it.type == TxType.EXPENSE && it.status == TxStatus.CONFIRMED && it.occurredAt >= from && it.occurredAt <= System.currentTimeMillis()
        }
        prefs.edit().putLong("ultimo", today.toEpochDay()).apply()
        if (week.isEmpty()) return

        val names = db.categoryDao().getAll().associate { it.id to it.name }
        val top = week.groupBy { it.categoryId }
            .mapValues { (_, list) -> list.sumOf { it.amountCents } }
            .entries.sortedByDescending { it.value }.take(3)
            .joinToString(", ") { (id, cents) -> "${names[id] ?: "Sin categoría"} ${Money.format(cents)}" }
        val budgets = db.budgetDao().getAll()
        val left = if (budgets.isEmpty()) "" else {
            val parents = CategoryTree.parents(db.categoryDao().getAll())
            val spent = Ledger.monthSummary(db.transactionDao().getAll(), YearMonth.now(), parents = parents).byCategory
            val remaining = budgets.sumOf { it.limitCents - (spent[it.categoryId] ?: 0L) }
            if (remaining >= 0) " Te quedan ${Money.format(remaining)} del presupuesto del mes." else " Vas ${Money.format(-remaining)} sobre el presupuesto del mes."
        }
        // El consejo más urgente de la semana, para que el resumen también diga qué hacer.
        val advice = Advisor.advise(
            AdviceInput(
                today = today,
                now = System.currentTimeMillis(),
                accounts = db.accountDao().getAll(),
                categories = db.categoryDao().getAll(),
                txs = db.transactionDao().getAll(),
                budgets = db.budgetDao().getAll(),
                bills = db.billDao().getAll(),
                autoBackup = settings.autoBackup,
                lastBackupAt = settings.lastBackupAt,
            ),
        ).firstOrNull()?.let { " Lo primero: ${it.title}." }.orEmpty()
        notifier.weeklySummary("Gastaste ${Money.format(week.sumOf { it.amountCents })} en ${week.size} movimientos. Lo más fuerte: $top.$left$advice")
    }

    /** Una vez por semana, el sábado: recuerda comparar los saldos con el banco y las billeteras. */
    private fun compareBalances(notifier: Notifier) {
        val today = LocalDate.now()
        if (today.dayOfWeek != DayOfWeek.SATURDAY) return
        val prefs = applicationContext.getSharedPreferences("resumen_semanal", Context.MODE_PRIVATE)
        if (prefs.getLong("comparar", 0) == today.toEpochDay()) return
        prefs.edit().putLong("comparar", today.toEpochDay()).apply()
        notifier.compareBalances()
    }

    override suspend fun doWork(): Result {
        val deps = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java)
        val settings = deps.settings().settings.first()
        val db = deps.database()

        // Al arrancar la app se pide reconectar el lector; se le da un momento antes de juzgar.
        delay(RECONNECT_GRACE_MS)
        CaptureHealth.problem(applicationContext)?.let { deps.notifier().captureDown(it) }
        runCatching { deps.budgetAlerts().check() }
        if (settings.weeklySummary) weeklySummary(db, deps.notifier(), settings)
        if (settings.balanceReminder) compareBalances(deps.notifier())

        if (!settings.paymentReminders) return Result.success()
        val txs = db.transactionDao().getAll()
        val today = LocalDate.now()
        val now = System.currentTimeMillis()

        // Pagos fijos del mes (internet, celular, cuotas) que aún no se registran.
        val bills = db.billDao().getAll()
        for (status in Bills.statuses(bills, txs, CategoryTree.parents(db.categoryDao().getAll()), today)) {
            if (status.bill.income) {
                if (!status.paid && status.daysLeft == 0L) deps.notifier().incomeExpected(status.bill.id, status.bill.name, status.bill.amountCents)
            } else if (!status.paid && status.daysLeft in REMIND_ON_DAYS) {
                deps.notifier().billDue(status.bill.id, status.bill.name, status.bill.amountCents, status.daysLeft, YearMonth.from(today).toString())
            }
        }

        for ((bill, daysLeft) in Bills.dueEarlyNextMonth(bills, today)) {
            if (daysLeft in REMIND_ON_DAYS) deps.notifier().billDue(bill.id, bill.name, bill.amountCents, daysLeft, YearMonth.from(today).plusMonths(1).toString())
        }

        val cards = db.accountDao().getAll().filter { it.type == AccountType.CREDIT_CARD && !it.archived }
        if (cards.isEmpty()) return Result.success()

        for (card in cards) {
            val status = CreditCard.status(card, txs, today, now)
            val daysLeft = ChronoUnit.DAYS.between(today, status.cycle.dueDate)
            // Un pago ya captado que espera en "Por revisar" cuenta: no se recuerda lo que ya se pagó.
            val awaiting = CreditCard.pendingPayments(card.id, txs)
            if (status.statementDueCents > awaiting && daysLeft in REMIND_ON_DAYS) {
                val accounts = db.accountDao().getAll()
                val owed = Ledger.balances(accounts, txs, now).filterKeys { id -> accounts.any { it.id == id && it.type == AccountType.PERSON } }
                val others = CreditCard.payments(card, txs, today, now, owedNow = owed).firstOrNull()?.othersCents ?: 0L
                deps.notifier().cardPaymentDue(card.id, card.name, status.statementDueCents, daysLeft, others)
            }
        }
        return Result.success()
    }

    companion object {
        private val REMIND_ON_DAYS = setOf(0L, 1L, 3L)
        private const val RECONNECT_GRACE_MS = 8_000L
        private const val WORK_NAME = "recordatorio_pago_tarjeta"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
