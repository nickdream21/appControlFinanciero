package app.controlfinanciero.data.backup

import kotlinx.coroutines.flow.first
import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AppDatabase
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.BudgetEntity
import app.controlfinanciero.data.db.GoalEntity
import app.controlfinanciero.data.db.CaptureSourceEntity
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.InstallmentPlanEntity
import app.controlfinanciero.data.db.MerchantRuleEntity
import app.controlfinanciero.data.db.ParserRuleEntity
import app.controlfinanciero.data.db.PlaceEntity
import app.controlfinanciero.data.db.TripEntity
import app.controlfinanciero.domain.Trips
import app.controlfinanciero.data.db.TransactionEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class BackupData(
    val version: Int = CURRENT_VERSION,
    val exportedAt: Long,
    val accounts: List<AccountEntity>,
    val categories: List<CategoryEntity>,
    val transactions: List<TransactionEntity>,
    val plans: List<InstallmentPlanEntity>,
    val budgets: List<BudgetEntity>,
    val sources: List<CaptureSourceEntity>,
    val rules: List<ParserRuleEntity>,
    val merchantRules: List<MerchantRuleEntity>,
    // Desde la versión 2. Con valor por defecto para poder leer backups anteriores.
    val places: List<PlaceEntity> = emptyList(),
    val trips: List<TripEntity> = emptyList(),
    // Desde la versión 3.
    val bills: List<BillEntity> = emptyList(),
    // Desde la versión 4.
    val goals: List<GoalEntity> = emptyList(),
    // Desde la versión 5: ajustes que cuesta volver a poner. Sin el nombre, tras restaurar se
    // dejaban de reconocer los traspasos entre cuentas propias.
    val ownerName: String? = null,
    val homeLatitude: Double? = null,
    val homeLongitude: Double? = null,
    val homeName: String? = null,
) {
    companion object {
        const val CURRENT_VERSION = 5
    }
}

class BackupException(message: String) : Exception(message)

@Singleton
class BackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val settings: app.controlfinanciero.data.SettingsStore,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Escribe todos los datos en [uri], cifrados con [password]. Devuelve cuántos movimientos incluye. */
    suspend fun export(uri: Uri, password: CharArray): Int = withContext(Dispatchers.IO) {
        val (encrypted, count) = exportBytes(password)
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(encrypted) }
            ?: throw IOException("No se pudo abrir el archivo de destino")
        count
    }

    /** El backup cifrado en memoria y cuántos movimientos incluye. Lo usa la copia automática. */
    suspend fun exportBytes(password: CharArray): Pair<ByteArray, Int> = withContext(Dispatchers.IO) {
        val data = snapshot()
        BackupCrypto.encrypt(json.encodeToString(BackupData.serializer(), data).toByteArray(), password) to data.transactions.size
    }

    /** Reemplaza todos los datos de la app por los del backup. Devuelve cuántos movimientos restauró. */
    suspend fun import(uri: Uri, password: CharArray): Int = apply(read(uri, password))

    /** Abre el backup sin tocar nada, para mostrar qué trae antes de reemplazar los datos. */
    suspend fun read(uri: Uri, password: CharArray): BackupData = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("No se pudo abrir el archivo")
        val plain = BackupCrypto.decrypt(bytes, password)
        val data = try {
            json.decodeFromString(BackupData.serializer(), plain.decodeToString())
        } catch (e: Exception) {
            throw BackupException("El archivo no tiene el formato esperado.")
        }
        if (data.version > BackupData.CURRENT_VERSION) throw BackupException("El backup es de una versión más nueva de la app.")
        data
    }

    /** Cuántos movimientos hay ahora en la app: lo que se perdería al restaurar. */
    suspend fun currentCount(): Int = withContext(Dispatchers.IO) { db.transactionDao().getAll().size }

    /** Reemplaza todos los datos por los de [data], ya leído con [read]. */
    suspend fun apply(data: BackupData): Int = withContext(Dispatchers.IO) {
        restore(data)
        data.ownerName?.let { settings.setOwnerName(it) }
        if (data.homeLatitude != null && data.homeLongitude != null) {
            settings.setHome(app.controlfinanciero.domain.GeoPoint(data.homeLatitude, data.homeLongitude), data.homeName)
        }
        data.transactions.size
    }

    suspend fun exportCsv(uri: Uri): Int = withContext(Dispatchers.IO) {
        val accounts = db.accountDao().getAll().associateBy { it.id }
        val categories = db.categoryDao().getAll().associateBy { it.id }
        val txs = db.transactionDao().getAll()
        val places = db.placeDao().getAll().associateBy { it.id }
        val trips = db.tripDao().getAll()
        val text = buildString {
            append("fecha,tipo,monto,cuenta,cuenta_destino,categoria,descripcion,nota,estado,origen,lugar,ciudad,viaje\n")
            for (tx in txs) {
                val fields = listOf(
                    Dates.toDate(tx.occurredAt).toString(),
                    tx.type.name,
                    "%d.%02d".format(tx.amountCents / 100, tx.amountCents % 100),
                    accounts[tx.accountId]?.name.orEmpty(),
                    tx.toAccountId?.let { accounts[it]?.name }.orEmpty(),
                    tx.categoryId?.let { categories[it]?.name }.orEmpty(),
                    tx.merchant.orEmpty(),
                    tx.note.orEmpty(),
                    tx.status.name,
                    tx.source.name,
                    tx.placeId?.let { places[it]?.name }.orEmpty(),
                    tx.placeId?.let { places[it]?.city }.orEmpty(),
                    Trips.tripOn(Dates.toDate(tx.occurredAt).toEpochDay(), trips)?.takeIf { !tx.tripExcluded }?.name.orEmpty(),
                )
                append(fields.joinToString(",") { csvField(it) }).append('\n')
            }
        }
        context.contentResolver.openOutputStream(uri, "wt")?.use {
            // BOM para que Excel reconozca UTF-8.
            it.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            it.write(text.toByteArray())
        } ?: throw IOException("No se pudo abrir el archivo de destino")
        txs.size
    }

    private fun csvField(value: String): String {
        // Evita que una hoja de cálculo interprete el texto como fórmula.
        val safe = if (value.firstOrNull() in setOf('=', '+', '-', '@')) "'$value" else value
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + safe.replace("\"", "\"\"") + "\""
        } else {
            safe
        }
    }

    private suspend fun snapshot(): BackupData = db.withTransaction {
        val current = settings.settings.first()
        BackupData(
            exportedAt = System.currentTimeMillis(),
            accounts = db.accountDao().getAll(),
            categories = db.categoryDao().getAll(),
            transactions = db.transactionDao().getAll(),
            plans = db.installmentPlanDao().getAll(),
            budgets = db.budgetDao().getAll(),
            sources = db.captureDao().getSources(),
            rules = db.captureDao().getRules(),
            merchantRules = db.captureDao().getMerchantRules(),
            places = db.placeDao().getAll(),
            trips = db.tripDao().getAll(),
            bills = db.billDao().getAll(),
            goals = db.goalDao().getAll(),
            ownerName = current.ownerName.ifBlank { null },
            homeLatitude = current.home?.latitude,
            homeLongitude = current.home?.longitude,
            homeName = current.homeName,
        )
    }

    private suspend fun restore(data: BackupData) = db.withTransaction {
        val capture = db.captureDao()
        db.transactionDao().clear()
        db.installmentPlanDao().clear()
        db.budgetDao().clear()
        db.categoryDao().clear()
        db.accountDao().clear()
        db.placeDao().clear()
        db.tripDao().clear()
        db.billDao().clear()
        db.goalDao().clear()
        capture.clearRaw()
        capture.clearSources()
        capture.clearRules()
        capture.clearMerchantRules()

        db.accountDao().insertAll(data.accounts)
        db.placeDao().insertAll(data.places)
        db.tripDao().insertAll(data.trips)
        db.categoryDao().insertAll(data.categories)
        db.installmentPlanDao().insertAll(data.plans)
        // Los avisos originales no viajan en el backup, así que se suelta la referencia.
        db.transactionDao().insertAll(data.transactions.map { it.copy(rawNotificationId = null) })
        db.budgetDao().insertAll(data.budgets)
        db.billDao().insertAll(data.bills)
        db.goalDao().insertAll(data.goals)
        capture.insertSources(data.sources)
        capture.insertRules(data.rules)
        capture.insertMerchantRules(data.merchantRules)
    }
}
