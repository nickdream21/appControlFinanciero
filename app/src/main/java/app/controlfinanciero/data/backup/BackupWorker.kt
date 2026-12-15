package app.controlfinanciero.data.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.notify.Notifier
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Copia diaria de todos los datos, cifrada con la contraseña del respaldo. La deja en la carpeta
 * elegida (conserva las últimas [KEEP]) y, si el usuario lo activó, en el archivo que Android sube
 * a su cuenta de Google. Avisa cuando lleva días sin poder hacerla.
 */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun settings(): SettingsStore
        fun backup(): BackupManager
        fun vault(): BackupVault
        fun notifier(): Notifier
    }

    override suspend fun doWork(): Result {
        val deps = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java)
        val settings = deps.settings().settings.first()
        if (!settings.autoBackup) {
            // Al desactivarlo no debe quedar nada que Android siga subiendo.
            cloudFile(applicationContext).delete()
            return Result.success()
        }

        val failure = runCatching {
            val password = deps.vault().load() ?: error("Falta la contraseña del respaldo")
            val folder = settings.backupFolder?.let(Uri::parse) ?: error("Falta la carpeta del respaldo")
            val (bytes, _) = deps.backup().exportBytes(password)
            writeToFolder(folder, bytes)
            val cloud = cloudFile(applicationContext)
            if (settings.cloudBackup) {
                cloud.parentFile?.mkdirs()
                cloud.writeBytes(bytes)
            } else {
                cloud.delete()
            }
            deps.settings().setLastBackup(System.currentTimeMillis())
        }.exceptionOrNull()

        if (failure != null) Log.e("Respaldo", "No se pudo crear la copia", failure)
        val last = deps.settings().settings.first().lastBackupAt
        val staleDays = (System.currentTimeMillis() - last) / DAY
        if (failure != null && (last == 0L || staleDays >= STALE_DAYS)) deps.notifier().backupStale(if (last == 0L) null else staleDays)
        return Result.success()
    }

    private fun writeToFolder(tree: Uri, bytes: ByteArray) {
        val resolver = applicationContext.contentResolver
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val existing = mutableListOf<Pair<String, String>>() // nombre, id
        resolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID),
            null, null, null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0) ?: continue
                if (name.startsWith(PREFIX) && name.endsWith(EXTENSION)) existing += name to cursor.getString(1)
            }
        }
        // Una copia por día. La de hoy se sobrescribe en su sitio: borrarla antes dejaría sin copia si la escritura falla.
        val todayName = "$PREFIX${LocalDate.now()}$EXTENSION"
        val target = existing.firstOrNull { it.first == todayName }?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it.second) }
            ?: DocumentsContract.createDocument(resolver, folder, "application/octet-stream", todayName)
            ?: error("No se pudo crear el archivo en la carpeta")
        resolver.openOutputStream(target, "wt")?.use { it.write(bytes) } ?: error("No se pudo escribir en la carpeta")

        existing.filter { it.first != todayName }
            .sortedByDescending { it.first }
            .drop(KEEP - 1)
            .forEach { (_, id) ->
                runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id)) }
            }
    }

    companion object {
        const val KEEP = 7
        private const val STALE_DAYS = 3L
        private const val DAY = 24 * 60 * 60 * 1000L
        private const val PREFIX = "control-financiero-"
        private const val EXTENSION = ".cfbk"
        private const val WORK_DAILY = "respaldo_diario"
        private const val WORK_NOW = "respaldo_ahora"

        /** Único archivo que Android incluye en la copia de la cuenta de Google (ver res/xml). */
        fun cloudFile(context: Context) = File(context.filesDir, "respaldo/control-financiero.cfbk")

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_DAILY, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun runNow(context: Context) {
            WorkManager.getInstance(context)
                .enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<BackupWorker>().build())
        }
    }
}
