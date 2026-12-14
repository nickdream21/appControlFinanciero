package app.controlfinanciero

import android.app.Application
import android.content.ComponentName
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import app.controlfinanciero.capture.PaymentNotificationListener
import app.controlfinanciero.data.backup.BackupWorker
import app.controlfinanciero.location.PlaceResolver
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.di.AppScope
import app.controlfinanciero.notify.Notifier
import app.controlfinanciero.notify.ReminderWorker
import app.controlfinanciero.update.UpdateWorker
import app.controlfinanciero.update.Updater
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import app.controlfinanciero.widget.FreeWidget
import javax.inject.Inject

@HiltAndroidApp
class FinanceApp : Application() {

    @Inject lateinit var repository: FinanceRepository

    @Inject lateinit var notifier: Notifier

    @Inject lateinit var updater: Updater

    @Inject lateinit var placeResolver: PlaceResolver

    @Inject @AppScope lateinit var scope: CoroutineScope

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        notifier.createChannels()
        ReminderWorker.schedule(this)
        BackupWorker.schedule(this)
        UpdateWorker.schedule(this)
        scope.launch {
            repository.seedIfEmpty()
            // Una sola vez por instalación: si luego el usuario quita una fuente, no vuelve.
            val prefs = getSharedPreferences("seed", MODE_PRIVATE)
            if (prefs.getInt("sources", 1) < 2) {
                repository.addKnownSources()
                prefs.edit().putInt("sources", 2).apply()
            }
            if (prefs.getInt("categories", 1) < 2) {
                repository.addServiceCategories()
                prefs.edit().putInt("categories", 2).apply()
            }
        }
        // Al abrir, por si hay versión nueva; sin conexión simplemente no se muestra nada.
        scope.launch { runCatching { updater.check(notify = false) } }
        placeResolver.schedule()
        reconnectNotificationReader()
        // El widget muestra lo libre: se repinta cuando cambian los movimientos, cuentas o pagos fijos.
        scope.launch {
            combine(repository.transactions, repository.accounts, repository.bills, repository.goals) { _, _, _, _ -> }
                .debounce(1_500)
                .collect { runCatching { FreeWidget.refresh(this@FinanceApp) } }
        }
    }

    /**
     * Tras actualizar la app, o cuando el sistema la cierra, Android a veces no vuelve a conectar
     * el lector de notificaciones y los avisos se pierden sin ningún error. Pedirlo en cada
     * arranque lo deja conectado; si ya lo estaba, no hace nada.
     */
    private fun reconnectNotificationReader() {
        if (packageName !in NotificationManagerCompat.getEnabledListenerPackages(this)) return
        runCatching {
            NotificationListenerService.requestRebind(ComponentName(this, PaymentNotificationListener::class.java))
        }
    }
}
