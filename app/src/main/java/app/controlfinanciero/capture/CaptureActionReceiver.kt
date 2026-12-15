package app.controlfinanciero.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.di.AppScope
import app.controlfinanciero.notify.Notifier
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Botón de categoría en el aviso "Gasto detectado": pone la categoría y confirma el movimiento
 * sin abrir la app.
 */
@AndroidEntryPoint
class CaptureActionReceiver : BroadcastReceiver() {

    @Inject lateinit var repository: FinanceRepository

    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val billId = intent.getLongExtra(EXTRA_BILL, 0)
        val month = intent.getStringExtra(EXTRA_MONTH)
        if (billId != 0L && month != null) {
            val pending = goAsync()
            scope.launch {
                try {
                    repository.markBillPaid(billId, month)
                    NotificationManagerCompat.from(context).cancel(Notifier.billNotificationId(billId))
                } catch (_: Exception) {
                    // Si falla, el pago sigue pendiente y se puede marcar desde Pagos fijos.
                } finally {
                    pending.finish()
                }
            }
            return
        }
        val txId = intent.getLongExtra(EXTRA_TX, 0)
        val categoryId = intent.getLongExtra(EXTRA_CATEGORY, 0)
        if (txId == 0L || categoryId == 0L) return
        val pending = goAsync()
        scope.launch {
            try {
                repository.confirmCaptured(txId, categoryId)
                NotificationManagerCompat.from(context).cancel(Notifier.ID_CAPTURE)
            } catch (_: Exception) {
                // Si falla, el movimiento sigue en "Por revisar".
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_TX = "tx"
        const val EXTRA_CATEGORY = "category"
        const val EXTRA_BILL = "bill"
        const val EXTRA_MONTH = "month"
    }
}
