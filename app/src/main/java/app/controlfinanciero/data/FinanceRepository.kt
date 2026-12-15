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
import app.controlfinanciero.data.db.RawNotificationEntity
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
        // Agua y Cable nacieron con el ícono de Vivienda y de Ocio; quien no los cambió recibe el propio.
        for (category in categoryDao.getAll()) {
            val icon = when {
                category.parentId == null -> null
                category.name == "Agua" && category.icon == "home" -> "water"
                category.name == "Cable y TV" && category.icon == "movie" -> "tv"
                else -> null
            }
            if (icon != null) categoryDao.upsert(category.copy(icon = icon))
        }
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

    /** Marca el pago fijo [id] como pagado en [month] ("2026-12"), desde el botón del recordatorio. */
    suspend fun markBillPaid(id: Long, month: String) {
        val bill = db.billDao().getAll().firstOrNull { it.id == id } ?: return
        db.billDao().upsert(bill.copy(paidMonth = month))
    }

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

    suspend fun saveCategory(category: CategoryEntity) = db.withTransaction {
        categoryDao.upsert(category)
        // El tope va en la categoría principal: al meterla dentro de otra, el suyo quedaría
        // escondido y contando en los avisos con gasto cero.
        if (category.id != 0L && category.parentId != null) budgetDao.delete(category.id)
    }

    /** Sube o baja una categoría entre sus hermanas (mismo tipo y misma categoría principal). */
    suspend fun moveCategory(id: Long, up: Boolean) = db.withTransaction {
        val all = categoryDao.getAll()
        val target = all.firstOrNull { it.id == id } ?: return@withTransaction
        val siblings = all.filter { it.kind == target.kind && it.parentId == target.parentId }.toMutableList()
        val from = siblings.indexOfFirst { it.id == id }
        val to = if (up) from - 1 else from + 1
        if (to !in siblings.indices) return@withTransaction
        siblings.add(to, siblings.removeAt(from))
        siblings.forEachIndexed { index, category -> if (category.sortOrder != index) categoryDao.upsert(category.copy(sortOrder = index)) }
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
        // Un número enmascarado ("*** 271") no identifica a nadie: no se aprende categoría por él.
        if (tx.categoryId != null && merchantKey.count { it.isLetter() } >= 2 && tx.type != TxType.TRANSFER) {
            captureDao.upsertMerchantRule(MerchantRuleEntity(merchantKey, tx.categoryId))
        }
        id
    }

    /** Categoría que se usó antes para ese comercio o persona, si hay alguna. */
    suspend fun learnedCategory(merchant: String): Long? {
        val key = merchant.normalizedKey()
        if (key.count { it.isLetter() } < 3) return null
        return app.controlfinanciero.domain.Suggestions.learnedCategory(key, captureDao.getMerchantRules())
    }

    /** Borra el movimiento y, si era un gasto repartido, lo que otros quedaron debiendo de él. */
    suspend fun deleteTransaction(id: Long) = db.withTransaction {
        txDao.getByGroup(id).forEach { if (it.id != id) txDao.delete(it.id) }
        txDao.delete(id)
    }

    /** Lo que otros deben de un gasto repartido (las transferencias "Su parte"). */
    suspend fun linkedTo(id: Long): List<TransactionEntity> = txDao.getByGroup(id).filter { it.id != id }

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
        /** Cuota que cobra el banco (con intereses), si se sabe. */
        installmentCents: Long? = null,
        /** La compra, o [owedCents] de ella, fue para esta persona y la tiene que devolver. */
        owedBy: Long? = null,
        owedCents: Long = 0,
    ): Long = db.withTransaction {
        @Suppress("NAME_SHADOWING")
        val location = location ?: replaces?.point
        val plan = InstallmentPlanEntity(
            accountId = accountId,
            categoryId = categoryId,
            description = description,
            totalCents = totalCents,
            installments = installments,
            firstChargeEpochDay = firstCharge.toEpochDay(),
            installmentCents = installmentCents?.takeIf { it > 0 },
            owedByAccountId = owedBy.takeIf { owedCents > 0 },
            owedCents = if (owedBy == null) 0 else owedCents.coerceIn(0, totalCents),
        )
        val planId = planDao.insert(plan)
        val charges = planRows(plan.copy(id = planId), fromNumber = 1, note = note, location = location)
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
     * Filas de las cuotas [fromNumber] en adelante de [plan]: un gasto por la parte propia y, si la
     * compra fue para otra persona, una transferencia de la tarjeta a su cuenta por la suya. Así
     * su deuda crece cada mes con la cuota, intereses incluidos.
     */
    private fun planRows(plan: InstallmentPlanEntity, fromNumber: Int, note: String?, location: GeoPoint?): List<TransactionEntity> {
        val first = LocalDate.ofEpochDay(plan.firstChargeEpochDay)
        val rows = mutableListOf<TransactionEntity>()
        Installments.amounts(plan).forEachIndexed { index, cents ->
            if (index + 1 < fromNumber) return@forEachIndexed
            val date = first.plusMonths(index.toLong())
            val base = TransactionEntity(
                amountCents = cents,
                type = TxType.EXPENSE,
                // La primera cuota conserva la hora real de la compra; las demás van a mediodía.
                occurredAt = if (index == 0 && date == LocalDate.now()) System.currentTimeMillis() else Dates.noon(date),
                accountId = plan.accountId,
                categoryId = plan.categoryId,
                merchant = plan.description,
                note = note,
                source = TxSource.INSTALLMENT,
                status = TxStatus.CONFIRMED,
                installmentPlanId = plan.id,
                installmentNumber = index + 1,
                // Todas las cuotas llevan el lugar de la compra, para que el mapa muestre dónde se
                // gastó cada mes; los viajes solo miran la primera.
                latitude = location?.latitude,
                longitude = location?.longitude,
            )
            val theirs = Installments.owedPart(cents, plan)
            if (cents - theirs > 0) rows += base.copy(amountCents = cents - theirs)
            if (theirs > 0) {
                rows += base.copy(
                    amountCents = theirs,
                    type = TxType.TRANSFER,
                    toAccountId = plan.owedByAccountId,
                    categoryId = null,
                    merchant = "Su parte: ${plan.description}".take(60),
                    latitude = null,
                    longitude = null,
                )
            }
        }
        return rows
    }

    /**
     * Corrige una compra en cuotas: cuota real del banco, número de cuotas, para quién fue. Solo
     * se rehacen las cuotas que aún no se cargan, salvo con [includeCharged], que rehace todas.
     */
    suspend fun updatePlan(plan: InstallmentPlanEntity, includeCharged: Boolean) = db.withTransaction {
        val old = txDao.getByPlan(plan.id)
        val now = System.currentTimeMillis()
        val kept = if (includeCharged) emptyList() else old.filter { it.occurredAt <= now }
        val keptNumber = kept.maxOfOrNull { it.installmentNumber ?: 0 } ?: 0
        val fixed = plan.copy(
            installments = plan.installments.coerceAtLeast(keptNumber).coerceAtLeast(1),
            installmentCents = plan.installmentCents?.takeIf { it > 0 },
            owedByAccountId = plan.owedByAccountId.takeIf { plan.owedCents > 0 },
            owedCents = if (plan.owedByAccountId == null) 0 else plan.owedCents.coerceIn(0, plan.totalCents),
        )
        old.filter { row -> kept.none { it.id == row.id } }.forEach { txDao.delete(it.id) }
        val sample = old.firstOrNull { it.type == TxType.EXPENSE } ?: old.firstOrNull()
        txDao.insertAll(planRows(fixed, fromNumber = keptNumber + 1, note = sample?.note, location = sample?.point))
        // Las cuotas que se conservan toman el nombre y la categoría nuevos.
        for (row in kept) {
            if (row.type == TxType.EXPENSE) txDao.update(row.copy(merchant = fixed.description, categoryId = fixed.categoryId))
        }
        planDao.update(fixed)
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
    /** Nombre propio para una zona ("Casa", "Trabajo") en vez del que da el mapa. */
    suspend fun renamePlace(id: Long, name: String) {
        if (name.isNotBlank()) db.placeDao().rename(id, name.trim().take(40))
    }

    /** Saca del viaje los gastos [ids]: siguen existiendo, pero ya no cuentan en su total. */
    suspend fun excludeFromTrip(ids: List<Long>) = db.withTransaction {
        for (id in ids) db.transactionDao().getById(id)?.let { db.transactionDao().update(it.copy(tripExcluded = true)) }
    }

    suspend fun saveTrip(trip: TripEntity) {
        val edited = trip.copy(edited = true)
        if (trip.id == 0L) db.tripDao().insert(edited) else db.tripDao().update(edited)
    }

    /** Lo oculta en lugar de borrarlo, para que la detección no lo vuelva a crear. */
    suspend fun dismissTrip(trip: TripEntity) = db.tripDao().update(trip.copy(dismissed = true))

    companion object {
        const val ADJUSTMENT = app.controlfinanciero.domain.Ledger.ADJUSTMENT
        const val RECEIVABLE = "Me deben"
        private const val TWIN_WINDOW = 5 * 60_000L
    }

    // Avisos capturados

    /** Descarta un movimiento capturado y marca su aviso como ignorado. */
    /** Aviso original del que salió un movimiento captado, si aún se conserva. */
    suspend fun rawOf(tx: TransactionEntity): RawNotificationEntity? = tx.rawNotificationId?.let { captureDao.getRaw(it) }

    /**
     * Un movimiento captado que en realidad es plata pasada entre cuentas propias: queda como
     * transferencia confirmada con [otherAccountId]. El aviso gemelo de la otra cuenta (mismo
     * monto, minutos cerca) se descarta para que no se cuente dos veces.
     */
    suspend fun markOwnTransfer(tx: TransactionEntity, otherAccountId: Long) = db.withTransaction {
        val incoming = tx.type == TxType.INCOME
        txDao.update(
            tx.copy(
                type = TxType.TRANSFER,
                accountId = if (incoming) otherAccountId else tx.accountId,
                toAccountId = if (incoming) tx.accountId else otherAccountId,
                categoryId = null,
                merchant = null,
                status = TxStatus.CONFIRMED,
            ),
        )
        val twin = txDao.getAll().firstOrNull {
            it.id != tx.id && it.status == TxStatus.PENDING && it.amountCents == tx.amountCents && it.type != tx.type &&
                kotlin.math.abs(it.occurredAt - tx.occurredAt) <= TWIN_WINDOW
        }
        if (twin != null) {
            txDao.delete(twin.id)
            twin.rawNotificationId?.let { captureDao.updateRaw(it, RawStatus.DUPLICATE, tx.id) }
        }
    }

    /**
     * Un ingreso captado que es el pago de lo que debe [person]: queda como transferencia de su
     * cuenta, y el nombre del aviso se recuerda para que el próximo pago se reconozca solo.
     */
    suspend fun markDebtPayment(tx: TransactionEntity, person: AccountEntity) = db.withTransaction {
        txDao.update(
            tx.copy(
                type = TxType.TRANSFER,
                accountId = person.id,
                toAccountId = tx.accountId,
                categoryId = null,
                merchant = "Pago de ${person.name}",
                status = TxStatus.CONFIRMED,
            ),
        )
        val payer = tx.merchant?.trim().orEmpty()
        // Un nombre de verdad (dos palabras o más): los números enmascarados no identifican a nadie.
        if (payer.split(' ').count { word -> word.count { it.isLetter() } >= 2 } >= 2) {
            accountDao.upsert(app.controlfinanciero.domain.People.withAlias(person, payer))
        }
    }

    /** Aviso aún por revisar que parece ser el mismo movimiento que se está anotando a mano. */
    suspend fun pendingTwin(type: TxType, amountCents: Long, date: LocalDate): TransactionEntity? {
        val from = Dates.startOfDay(date)
        val to = Dates.startOfDay(date.plusDays(1))
        return txDao.getAll().firstOrNull {
            it.status == TxStatus.PENDING && it.type == type && it.amountCents == amountCents && it.occurredAt in from until to
        }
    }

    /** Deshace una confirmación o un descarte hecho en "Por revisar": [tx] vuelve como estaba. */
    suspend fun restorePending(tx: TransactionEntity, discarded: Boolean) = db.withTransaction {
        if (discarded) {
            if (txDao.getById(tx.id) == null) txDao.insert(tx)
            tx.rawNotificationId?.let { captureDao.updateRaw(it, RawStatus.PARSED, tx.id) }
        } else {
            txDao.update(tx)
        }
    }

    suspend fun discardCaptured(tx: TransactionEntity) = db.withTransaction {
        txDao.delete(tx.id)
        tx.rawNotificationId?.let { captureDao.updateRaw(it, RawStatus.IGNORED, null) }
    }
}
