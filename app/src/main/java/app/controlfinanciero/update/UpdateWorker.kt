package app.controlfinanciero.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

/** Dos veces al día, con conexión, revisa si se publicó una versión nueva y avisa. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun updater(): Updater
    }

    override suspend fun doWork(): Result {
        val updater = EntryPointAccessors.fromApplication(applicationContext, Dependencies::class.java).updater()
        // Sin conexión o con GitHub caído no pasa nada: se reintenta en la siguiente ronda.
        runCatching { updater.check(notify = true) }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "buscar_actualizacion"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
