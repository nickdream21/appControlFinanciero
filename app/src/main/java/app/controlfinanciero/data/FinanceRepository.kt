package app.controlfinanciero.data

import androidx.room.withTransaction
import app.controlfinanciero.capture.StatementItem
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.normalizedKey
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.AppDatabase
import app.controlfinanciero.data.db.BudgetEntity
import app.controlfinanciero.data.db.GoalEntity
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.data.db.InstallmentPlanEntity
import app.controlfinanciero.data.db.MerchantRuleEntity
import app.controlfinanciero.data.db.PlaceEntity
import app.controlfinanciero.data.db.TripEntity
import app.controlfinanciero.domain.GeoPoint
import app.controlfinanciero.data.db.RawStatus
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxSource
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.Installments
import app.controlfinanciero.domain.point
import app.controlfinanciero.notify.BudgetAlerts
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FinanceRepository @Inject constructor(
    private val db: AppDatabase,
    private val budgetAlerts: BudgetAlerts,
) {

    private val accountDao = db.accountDao()
    private val categoryDao = db.categoryDao()
    private val txDao = db.transactionDao()
    private val planDao = db.installmentPlanDao()
    private val budgetDao = db.budgetDao()
    private val captureDao = db.captureDao()

    val accounts: Flow<List<AccountEntity>> = accountDao.observeAll()
    val categories: Flow<List<CategoryEntity>> = categoryDao.observeAll()
    val transactions: Flow<List<TransactionEntity>> = txDao.observeAll()
    val plans: Flow<List<InstallmentPlanEntity>> = planDao.observeAll()
    val budgets: Flow<List<BudgetEntity>> = budgetDao.observeAll()
    val goals: Flow<List<GoalEntity>> = db.goalDao().observeAll()
    val places: Flow<List<PlaceEntity>> = db.placeDao().observeAll()
    val trips: Flow<List<TripEntity>> = db.tripDao().observeVisible()
    val bills: Flow<List<BillEntity>> = db.billDao().observeAll()

    /** Avisos con monto que ninguna regla supo leer. */
    val unrecognizedCount: Flow<Int> = captureDao.observeRaw(RawStatus.UNRECOGNIZED).map { it.size }

    suspend fun seedIfEmpty() = db.withTransaction {
        if (categoryDao.count() > 0) return@withTransaction
        accountDao.insertAll(SeedData.accounts)
        categoryDao.insertAll(SeedData.categories)
        captureDao.insertSources(SeedData.sources)
        captureDao.insertRules(SeedData.rules)
    }

    /** Suma las fuentes conocidas que aún no existían, sin tocar las que el usuario ya tiene. */
    suspend fun addKnownSources() = captureDao.insertSources(SeedData.addedLater)

    /** Crea las subcategorías de "Servicios" (Internet, Celular, Luz…) si esa categoría existe y aún no tiene. */
    suspend fun addServiceCategories() = db.withTransaction {
        val all = categoryDao.getAll()
        val services = all.firstOrNull { it.kind == CategoryKind.EXPENSE && it.parentId == null && it.name.equals("Servicios", ignoreCase = true) }
            ?: return@withTransaction
        if (all.any { it.parentId == services.id }) return@withTransaction
        categoryDao.insertAll(
            SeedData.serviceChildren.mapIndexed { index, (name, icon, color) ->
                CategoryEntity(name = name, kind = CategoryKind.EXPENSE, icon = icon, color = color, parentId = services.id, sortOrder = index)
            },
        )
    }

    // Pagos fijos

    suspend fun saveBill(bill: BillEntity) {
        db.billDao().upsert(bill)
    }

    suspend fun deleteBill(id: Long) = db.billDao().delete(id)

    // Cuentas

    suspend fun saveAccount(account: AccountEntity) {
        accountDao.upsert(account)
    }

    /** Cuenta donde se anota lo que otras personas le deben al usuario; se crea la primera vez. */
    suspend fun receivableAccountId(): Long = db.withTransaction {
        val all = accountDao.getAll()
        val people = all.filter { it.type == AccountType.PERSON && !it.archived }
        // La cuenta general si existe; si solo hay una persona, es a quien se le anota.
        (people.firstOrNull { it.name.equals(RECEIVABLE, ignoreCase = true) } ?: people.singleOrNull())?.id
            ?: accountDao.upsert(AccountEntity(name = RECEIVABLE, type = AccountType.PERSON, color = 0xFFFF9F0A, sortOrder = all.size))
    }

    /**
     * "Ya me pagó" / "Ya le pagué": mueve [cents] entre la persona y [moneyAccountId]. Con
     * [theyPaid] la plata entra a la cuenta del usuario; si no, sale de ella.
     */
    suspend fun settleDebt(person: AccountEntity, moneyAccountId: Long, cents: Long, theyPaid: Boolean) {
        if (cents <= 0) return
        saveTransaction(
            TransactionEntity(
                amountCents = cents,
                type = TxType.TRANSFER,
                occurredAt = System.currentTimeMillis(),
                accountId = if (theyPaid) person.id else moneyAccountId,
                toAccountId = if (theyPaid) moneyAccountId else person.id,
                merchant = if (theyPaid) "Pago de ${person.name}" else "Pago a ${person.name}",
            ),
        )
    }

    /** Borra la cuenta si no tiene movimientos; si los tiene, la archiva para conservar el historial. */
    suspend fun removeAccount(account: AccountEntity): Boolean = db.withTransaction {
        if (txDao.countForAccount(account.id) == 0) {
            accountDao.delete(account.id)
            true
        } else {
            accountDao.upsert(account.copy(archived = true))
            false
        }
    }

    // Categorías

    suspend fun saveCategory(category: CategoryEntity) {
        categoryDao.upsert(category)
    }

    suspend fun deleteCategory(id: Long) = db.withTransaction {
        txDao.clearCategory(id)
        budgetDao.delete(id)
        captureDao.deleteMerchantRulesFor(id)
        db.billDao().clearCategory(id)
        categoryDao.detachChildren(id)
        categoryDao.delete(id)
    }

    // Movimientos

    suspend fun getTransaction(id: Long): TransactionEntity? = txDao.getById(id)

    /** Guarda el movimiento y aprende la categoría del comercio para futuras capturas. */
    suspend fun saveTransaction(tx: TransactionEntity): Long {
        val id = storeTransaction(tx)
        if (tx.type == TxType.EXPENSE) budgetAlerts.check()
        return id
    }

    private suspend fun storeTransaction(tx: TransactionEntity): Long = db.withTransaction {
        val id = if (tx.id == 0L) {
            txDao.insert(tx)
        } else {
            txDao.update(tx)
            tx.id
        }
        val merchantKey = tx.merchant?.normalizedKey().orEmpty()
        if (tx.categoryId != null && merchantKey.length >= 2 && tx.type != TxType.TRANSFER) {
            captureDao.upsertMerchantRule(MerchantRuleEntity(merchantKey, tx.categoryId))
        }
        id
    }

    suspend fun deleteTransaction(id: Long) = txDao.delete(id)

    /**
     * Diferencia con el banco que el usuario no supo explicar: queda como un movimiento visible
     * ("Ajuste de saldo") en vez de esconderse en el saldo de partida. [diffCents] negativo es
     * plata que falta.
     */
    suspend fun adjustBalance(accountId: Long, diffCents: Long) {
        if (diffCents == 0L) return
        saveTransaction(
            TransactionEntity(
                amountCents = kotlin.math.abs(diffCents),
                type = if (diffCents < 0) TxType.EXPENSE else TxType.INCOME,
                occurredAt = System.currentTimeMillis(),
                accountId = accountId,
                merchant = ADJUSTMENT,
                note = "Diferencia al comparar con el saldo real",
            ),
        )
    }

    /** Confirma un movimiento captado con la categoría elegida desde su aviso. */
    suspend fun confirmCaptured(txId: Long, categoryId: Long) {
        val tx = txDao.getById(txId) ?: return
        if (tx.status != TxStatus.PENDING || categoryDao.getAll().none { it.id == categoryId }) return
        saveTransaction(tx.copy(categoryId = categoryId, status = TxStatus.CONFIRMED))
    }

    suspend fun confirmAllPending() {
        txDao.confirmAllPending()
        budgetAlerts.check()
    }

    // Cuotas

    /** Registra una compra en cuotas: crea el plan y un gasto por cada cuota mensual. */
    suspend fun createInstallmentPurchase(
        accountId: Long,
        categoryId: Long?,
        description: String,
        note: String?,
        totalCents: Long,
        installments: Int,
        firstCharge: LocalDate,
        location: GeoPoint? = null,
        /** Consumo captado de un aviso que es esta misma compra: las cuotas lo reemplazan. */
        replaces: TransactionEntity? = null,
    ): Long = db.withTransaction {
        @Suppress("NAME_SHADOWING")
        val location = location ?: replaces?.point
        val planId = planDao.insert(
            InstallmentPlanEntity(
                accountId = accountId,
                categoryId = categoryId,
                description = description,
                totalCents = totalCents,
                installments = installments,
                firstChargeEpochDay = firstCharge.toEpochDay(),
            ),
        )
        val charges = Installments.schedule(totalCents, installments, firstCharge).mapIndexed { index, (date, cents) ->
            TransactionEntity(
                amountCents = cents,
                type = TxType.EXPENSE,
                // La primera cuota conserva la hora real de la compra; las demás van a mediodía.
                occurredAt = if (index == 0 && date == LocalDate.now()) System.currentTimeMillis() else Dates.noon(date),
                accountId = accountId,
                categoryId = categoryId,
                merchant = description,
                note = note,
                source = TxSource.INSTALLMENT,
                status = TxStatus.CONFIRMED,
                installmentPlanId = planId,
                installmentNumber = index + 1,
                // La compra ocurrió una sola vez: solo la primera cuota lleva la ubicación.
                latitude = location?.latitude.takeIf { index == 0 },
                longitude = location?.longitude.takeIf { index == 0 },
            )
        }
        txDao.insertAll(charges)
        if (replaces != null) {
            txDao.delete(replaces.id)
            replaces.rawNotificationId?.let { captureDao.updateRaw(it, RawStatus.DUPLICATE, txDao.firstOfPlan(planId)?.id) }
        }
        val merchantKey = description.normalizedKey()
        if (categoryId != null && merchantKey.length >= 2) {
            captureDao.upsertMerchantRule(MerchantRuleEntity(merchantKey, categoryId))
        }
        planId
    }

    /**
     * Registra consumos leídos de una captura de la app del banco. De una compra en cuotas solo se
     * crean las cuotas que faltan desde la que muestra el banco; las anteriores ya se pagaron.
     */
    suspend fun importStatement(cardId: Long, items: List<StatementItem>) = db.withTransaction {
        for (item in items) {
            val categoryId = captureDao.getMerchantRule(item.merchant.normalizedKey())?.categoryId
            val remaining = item.installments - item.installmentNumber + 1
            if (remaining > 1) {
                createInstallmentPurchase(cardId, categoryId, item.merchant, null, item.cents * remaining, remaining, item.date)
            } else {
                txDao.insert(
                    TransactionEntity(
                        amountCents = item.cents,
                        type = TxType.EXPENSE,
                        occurredAt = Dates.noon(item.date),
                        accountId = cardId,
                        categoryId = categoryId,
                        merchant = item.merchant,
                    ),
                )
            }
        }
    }

    /**
     * Consumo captado de un aviso en esa tarjeta por el total de una compra que se va a anotar en
     * cuotas, de ese día o los dos vecinos. Si existe, anotar las cuotas lo duplicaría.
     */
    suspend fun capturedChargeFor(accountId: Long, totalCents: Long, date: LocalDate): TransactionEntity? =
        txDao.findCapturedCharges(
            accountId, totalCents,
            Dates.startOfDay(date.minusDays(2)), Dates.startOfDay(date.plusDays(3)),
        ).firstOrNull()

    suspend fun deletePlan(planId: Long) = db.withTransaction {
        txDao.deleteByPlan(planId)
        planDao.delete(planId)
    }

    // Presupuestos

    suspend fun saveGoal(goal: GoalEntity) {
        db.goalDao().upsert(goal.copy(savedCents = goal.savedCents.coerceAtLeast(0)))
    }

    suspend fun deleteGoal(id: Long) = db.goalDao().delete(id)

    suspend fun setBudget(categoryId: Long, limitCents: Long?) {
        if (limitCents == null || limitCents <= 0) budgetDao.delete(categoryId)
        else budgetDao.upsert(BudgetEntity(categoryId, limitCents))
    }

    // Viajes

    /** Guarda un viaje creado o editado a mano; queda protegido de la detección automática. */
    suspend fun saveTrip(trip: TripEntity) {
        val edited = trip.copy(edited = true)
        if (trip.id == 0L) db.tripDao().insert(edited) else db.tripDao().update(edited)
    }

    /** Lo oculta en lugar de borrarlo, para que la detección no lo vuelva a crear. */
    suspend fun dismissTrip(trip: TripEntity) = db.tripDao().update(trip.copy(dismissed = true))

    companion object {
        const val ADJUSTMENT = "Ajuste de saldo"
        const val RECEIVABLE = "Me deben"
    }

    // Avisos capturados

    /** Descarta un movimiento capturado y marca su aviso como ignorado. */
    suspend fun discardCaptured(tx: TransactionEntity) = db.withTransaction {
        txDao.delete(tx.id)
        tx.rawNotificationId?.let { captureDao.updateRaw(it, RawStatus.IGNORED, null) }
    }
}
