package app.controlfinanciero.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY sortOrder, id")
    suspend fun getAll(): List<AccountEntity>

    @Upsert
    suspend fun upsert(account: AccountEntity): Long

    @Insert
    suspend fun insertAll(accounts: List<AccountEntity>)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM accounts")
    suspend fun clear()
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY sortOrder, id")
    suspend fun getAll(): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int

    @Upsert
    suspend fun upsert(category: CategoryEntity): Long

    @Insert
    suspend fun insertAll(categories: List<CategoryEntity>)

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun delete(id: Long)

    /** Las subcategorías de una categoría que se borra pasan a ser principales. */
    @Query("UPDATE categories SET parentId = NULL WHERE parentId = :id")
    suspend fun detachChildren(id: Long)

    @Query("DELETE FROM categories")
    suspend fun clear()
}

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY occurredAt DESC, id DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY occurredAt DESC, id DESC")
    suspend fun getAll(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getById(id: Long): TransactionEntity?

    @Insert
    suspend fun insert(tx: TransactionEntity): Long

    @Insert
    suspend fun insertAll(txs: List<TransactionEntity>)

    @Update
    suspend fun update(tx: TransactionEntity)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM transactions WHERE installmentPlanId = :planId")
    suspend fun deleteByPlan(planId: Long)

    @Query("SELECT COUNT(*) FROM transactions WHERE accountId = :accountId OR toAccountId = :accountId")
    suspend fun countForAccount(accountId: Long): Int

    @Query("UPDATE transactions SET categoryId = NULL WHERE categoryId = :categoryId")
    suspend fun clearCategory(categoryId: Long)

    @Query("UPDATE transactions SET status = 'CONFIRMED' WHERE status = 'PENDING'")
    suspend fun confirmAllPending()

    @Query(
        "SELECT * FROM transactions WHERE source IN ('NOTIFICATION', 'SMS') AND type = :type " +
            "AND amountCents = :amountCents AND occurredAt BETWEEN :from AND :to",
    )
    suspend fun findCaptured(type: TxType, amountCents: Long, from: Long, to: Long): List<TransactionEntity>

    /**
     * Movimientos que llegaron por una app (o que se marcaron con su nombre) y están en otra
     * cuenta. No cuenta transferencias ni lo cargado a tarjetas de crédito.
     */
    @Query(
        "SELECT COUNT(*) FROM transactions WHERE (sourceKey = :sourceKey OR (sourceKey IS NULL AND channel = :label)) " +
            "AND type != 'TRANSFER' AND accountId != :accountId " +
            "AND accountId NOT IN (SELECT id FROM accounts WHERE type = 'CREDIT_CARD')",
    )
    suspend fun countFromSourceElsewhere(sourceKey: String, label: String, accountId: Long): Int

    @Query(
        "UPDATE transactions SET accountId = :accountId WHERE (sourceKey = :sourceKey OR (sourceKey IS NULL AND channel = :label)) " +
            "AND type != 'TRANSFER' AND accountId != :accountId " +
            "AND accountId NOT IN (SELECT id FROM accounts WHERE type = 'CREDIT_CARD')",
    )
    suspend fun moveFromSource(sourceKey: String, label: String, accountId: Long): Int

    /** Abonos ya registrados a una tarjeta por ese monto, capturados o a mano. */
    @Query(
        "SELECT * FROM transactions WHERE type = 'TRANSFER' AND toAccountId = :cardId AND amountCents = :amountCents " +
            "AND occurredAt BETWEEN :from AND :to",
    )
    suspend fun findCardPayments(cardId: Long, amountCents: Long, from: Long, to: Long): List<TransactionEntity>

    /** Cargos de una cuenta por ese mismo monto, registrados a mano o importados del banco. */
    @Query(
        "SELECT * FROM transactions WHERE accountId = :accountId AND type = 'EXPENSE' AND amountCents = :amountCents " +
            "AND source IN ('MANUAL', 'INSTALLMENT') AND occurredAt BETWEEN :from AND :to",
    )
    suspend fun findEntered(accountId: Long, amountCents: Long, from: Long, to: Long): List<TransactionEntity>

    /** Consumos captados de un aviso en esa cuenta por ese monto. */
    @Query(
        "SELECT * FROM transactions WHERE accountId = :accountId AND type = 'EXPENSE' AND amountCents = :amountCents " +
            "AND source IN ('NOTIFICATION', 'SMS') AND occurredAt BETWEEN :from AND :to ORDER BY occurredAt DESC",
    )
    suspend fun findCapturedCharges(accountId: Long, amountCents: Long, from: Long, to: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE installmentPlanId = :planId ORDER BY installmentNumber")
    suspend fun getByPlan(planId: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE groupId = :groupId")
    suspend fun getByGroup(groupId: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE installmentPlanId = :planId ORDER BY installmentNumber LIMIT 1")
    suspend fun firstOfPlan(planId: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE latitude IS NOT NULL AND longitude IS NOT NULL AND placeId IS NULL")
    suspend fun getWithoutPlace(): List<TransactionEntity>

    @Query("UPDATE transactions SET placeId = :placeId WHERE id = :id")
    suspend fun setPlace(id: Long, placeId: Long)

    @Query("DELETE FROM transactions")
    suspend fun clear()
}

@Dao
interface PlaceDao {
    @Query("SELECT * FROM places")
    fun observeAll(): Flow<List<PlaceEntity>>

    @Query("SELECT * FROM places")
    suspend fun getAll(): List<PlaceEntity>

    @Insert
    suspend fun insert(place: PlaceEntity): Long

    @Insert
    suspend fun insertAll(places: List<PlaceEntity>)

    @Query("UPDATE places SET name = :name WHERE id = :id")
    suspend fun rename(id: Long, name: String)

    @Query("DELETE FROM places")
    suspend fun clear()
}

@Dao
interface TripDao {
    @Query("SELECT * FROM trips WHERE dismissed = 0 ORDER BY startEpochDay DESC")
    fun observeVisible(): Flow<List<TripEntity>>

    @Query("SELECT * FROM trips")
    suspend fun getAll(): List<TripEntity>

    @Insert
    suspend fun insert(trip: TripEntity): Long

    @Insert
    suspend fun insertAll(trips: List<TripEntity>)

    @Update
    suspend fun update(trip: TripEntity)

    /** Borra los viajes detectados automáticamente que el usuario no tocó, para recalcularlos. */
    @Query("DELETE FROM trips WHERE edited = 0 AND dismissed = 0")
    suspend fun deleteAutomatic()

    @Query("DELETE FROM trips WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM trips")
    suspend fun clear()
}

@Dao
interface InstallmentPlanDao {
    @Query("SELECT * FROM installment_plans ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<InstallmentPlanEntity>>

    @Query("SELECT * FROM installment_plans")
    suspend fun getAll(): List<InstallmentPlanEntity>

    /** Compras en cuotas de una tarjeta cuyo total es ese monto. */
    @Query("SELECT * FROM installment_plans WHERE accountId = :accountId AND totalCents = :totalCents")
    suspend fun findByTotal(accountId: Long, totalCents: Long): List<InstallmentPlanEntity>

    @Insert
    suspend fun insert(plan: InstallmentPlanEntity): Long

    @Update
    suspend fun update(plan: InstallmentPlanEntity)

    @Query("SELECT * FROM installment_plans WHERE id = :id")
    suspend fun getById(id: Long): InstallmentPlanEntity?

    @Insert
    suspend fun insertAll(plans: List<InstallmentPlanEntity>)

    @Query("DELETE FROM installment_plans WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM installment_plans")
    suspend fun clear()
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets")
    fun observeAll(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets")
    suspend fun getAll(): List<BudgetEntity>

    @Upsert
    suspend fun upsert(budget: BudgetEntity)

    @Insert
    suspend fun insertAll(budgets: List<BudgetEntity>)

    @Query("DELETE FROM budgets WHERE categoryId = :categoryId")
    suspend fun delete(categoryId: Long)

    @Query("DELETE FROM budgets")
    suspend fun clear()
}

@Dao
interface CaptureDao {
    // Avisos crudos
    @Insert
    suspend fun insertRaw(raw: RawNotificationEntity): Long

    @Query("UPDATE raw_notifications SET status = :status, transactionId = :transactionId WHERE id = :id")
    suspend fun updateRaw(id: Long, status: RawStatus, transactionId: Long?)

    @Query("SELECT * FROM raw_notifications WHERE id = :id")
    suspend fun getRaw(id: Long): RawNotificationEntity?

    @Query("SELECT * FROM raw_notifications WHERE status = :status ORDER BY postedAt DESC LIMIT 200")
    fun observeRaw(status: RawStatus): Flow<List<RawNotificationEntity>>

    /** Lo último que se leyó, sea cual sea su resultado: sirve para saber por qué algo no se anotó. */
    @Query("SELECT * FROM raw_notifications ORDER BY postedAt DESC LIMIT 80")
    fun observeRecentRaw(): Flow<List<RawNotificationEntity>>

    @Query("SELECT * FROM raw_notifications WHERE status = :status ORDER BY postedAt")
    suspend fun getRawByStatus(status: RawStatus): List<RawNotificationEntity>

    @Query("SELECT COUNT(*) FROM raw_notifications WHERE sourceKey = :sourceKey AND text = :text AND postedAt >= :since")
    suspend fun countSameText(sourceKey: String, text: String, since: Long): Int

    /** Avisos ya guardados de esa fuente con exactamente esa hora de publicación. */
    @Query("SELECT COUNT(*) FROM raw_notifications WHERE sourceKey = :sourceKey AND postedAt = :postedAt")
    suspend fun countPostedAt(sourceKey: String, postedAt: Long): Int

    @Query("DELETE FROM raw_notifications WHERE postedAt < :before AND status != 'UNRECOGNIZED'")
    suspend fun pruneRaw(before: Long)

    @Query("DELETE FROM raw_notifications")
    suspend fun clearRaw()

    // Fuentes
    @Query("SELECT * FROM capture_sources ORDER BY kind, label")
    fun observeSources(): Flow<List<CaptureSourceEntity>>

    @Query("SELECT * FROM capture_sources")
    suspend fun getSources(): List<CaptureSourceEntity>

    @Query("SELECT * FROM capture_sources WHERE `key` = :key")
    suspend fun getSource(key: String): CaptureSourceEntity?

    @Upsert
    suspend fun upsertSource(source: CaptureSourceEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSources(sources: List<CaptureSourceEntity>)

    @Query("DELETE FROM capture_sources WHERE `key` = :key")
    suspend fun deleteSource(key: String)

    @Query("DELETE FROM capture_sources")
    suspend fun clearSources()

    // Reglas de lectura
    @Query("SELECT * FROM parser_rules ORDER BY priority DESC, id")
    fun observeRules(): Flow<List<ParserRuleEntity>>

    @Query("SELECT * FROM parser_rules ORDER BY priority DESC, id")
    suspend fun getRules(): List<ParserRuleEntity>

    @Upsert
    suspend fun upsertRule(rule: ParserRuleEntity): Long

    @Insert
    suspend fun insertRules(rules: List<ParserRuleEntity>)

    @Query("DELETE FROM parser_rules WHERE id = :id")
    suspend fun deleteRule(id: Long)

    @Query("DELETE FROM parser_rules")
    suspend fun clearRules()

    // Comercio -> categoría
    @Query("SELECT * FROM merchant_rules WHERE merchantKey = :key")
    suspend fun getMerchantRule(key: String): MerchantRuleEntity?

    @Query("SELECT * FROM merchant_rules")
    suspend fun getMerchantRules(): List<MerchantRuleEntity>

    @Upsert
    suspend fun upsertMerchantRule(rule: MerchantRuleEntity)

    @Insert
    suspend fun insertMerchantRules(rules: List<MerchantRuleEntity>)

    @Query("DELETE FROM merchant_rules WHERE categoryId = :categoryId")
    suspend fun deleteMerchantRulesFor(categoryId: Long)

    @Query("DELETE FROM merchant_rules")
    suspend fun clearMerchantRules()
}

@Dao
interface BillDao {
    @Query("SELECT * FROM bills ORDER BY dueDay, id")
    fun observeAll(): Flow<List<BillEntity>>

    @Query("SELECT * FROM bills ORDER BY dueDay, id")
    suspend fun getAll(): List<BillEntity>

    @Upsert
    suspend fun upsert(bill: BillEntity): Long

    @Insert
    suspend fun insertAll(bills: List<BillEntity>)

    @Query("UPDATE bills SET categoryId = NULL WHERE categoryId = :categoryId")
    suspend fun clearCategory(categoryId: Long)

    @Query("DELETE FROM bills WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM bills")
    suspend fun clear()
}

@Dao
interface GoalDao {
    @Query("SELECT * FROM goals ORDER BY id")
    fun observeAll(): Flow<List<GoalEntity>>

    @Query("SELECT * FROM goals ORDER BY id")
    suspend fun getAll(): List<GoalEntity>

    @Upsert
    suspend fun upsert(goal: GoalEntity): Long

    @Insert
    suspend fun insertAll(goals: List<GoalEntity>)

    @Query("DELETE FROM goals WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM goals")
    suspend fun clear()
}
