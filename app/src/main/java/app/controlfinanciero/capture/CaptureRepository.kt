package app.controlfinanciero.capture

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.controlfinanciero.data.db.AppDatabase
import app.controlfinanciero.data.db.CaptureSourceEntity
import app.controlfinanciero.data.db.ParserRuleEntity
import app.controlfinanciero.data.db.RawNotificationEntity
import app.controlfinanciero.data.db.RawStatus
import app.controlfinanciero.data.db.SourceKind
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class InstalledApp(val packageName: String, val label: String)

@Singleton
class CaptureRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    db: AppDatabase,
    private val processor: CaptureProcessor,
) {
    private val dao = db.captureDao()
    private val txDao = db.transactionDao()

    val sources: Flow<List<CaptureSourceEntity>> = dao.observeSources()
    val rules: Flow<List<ParserRuleEntity>> = dao.observeRules()
    val unrecognized: Flow<List<RawNotificationEntity>> = dao.observeRaw(RawStatus.UNRECOGNIZED)
    val recent: Flow<List<RawNotificationEntity>> = dao.observeRecentRaw()

    suspend fun saveSource(source: CaptureSourceEntity) = dao.upsertSource(source)

    /** Cuántos movimientos ya capturados de esa app están en una cuenta distinta de [accountId]. */
    suspend fun countElsewhere(source: CaptureSourceEntity, accountId: Long): Int =
        txDao.countFromSourceElsewhere(source.key, source.label, accountId)

    /** Pasa a la cuenta enlazada lo que esa app ya había capturado. */
    suspend fun moveToLinkedAccount(source: CaptureSourceEntity, accountId: Long): Int =
        txDao.moveFromSource(source.key, source.label, accountId)
    suspend fun removeSource(key: String) = dao.deleteSource(key)

    suspend fun saveRule(rule: ParserRuleEntity) {
        dao.upsertRule(rule)
    }

    suspend fun deleteRule(id: Long) = dao.deleteRule(id)

    suspend fun ignoreRaw(id: Long) = dao.updateRaw(id, RawStatus.IGNORED, null)

    /** Marca un aviso como resuelto por un movimiento que el usuario registró a mano. */
    suspend fun linkRaw(id: Long, transactionId: Long) = dao.updateRaw(id, RawStatus.PARSED, transactionId)

    suspend fun reprocessUnrecognized(): Int = processor.reprocessUnrecognized()

    /** Apps instaladas con ícono de inicio, para elegir cuáles monitorear. */
    suspend fun installedApps(): List<InstalledApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, 0)
            .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun newAppSource(app: InstalledApp) = CaptureSourceEntity(app.packageName, app.label, SourceKind.APP)
}

object CapturePermissions {
    fun notificationAccessGranted(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun smsGranted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
}
