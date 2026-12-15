package app.controlfinanciero.capture

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.controlfinanciero.di.AppScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Recibe las notificaciones del sistema. Solo se procesan las de apps marcadas como fuente en
 * Ajustes > Captura automática; el resto se descarta sin guardarse.
 */
@AndroidEntryPoint
class PaymentNotificationListener : NotificationListenerService() {

    @Inject lateinit var processor: CaptureProcessor

    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onListenerConnected() {
        Log.i(TAG, "Lector de notificaciones conectado")
        CaptureHealth.listenerConnected = true
        // Recupera los avisos que llegaron mientras el lector estaba desconectado y siguen en la
        // barra. Los que ya se habían leído se descartan por repetidos.
        runCatching { activeNotifications }.getOrNull()?.forEach(::onNotificationPosted)
    }

    override fun onListenerDisconnected() {
        CaptureHealth.listenerConnected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val notification = sbn.notification ?: return
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val body = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()
            ?.takeIf { it.isNotBlank() }

        val packageName = sbn.packageName
        // Algunos avisos traen el monto solo en el título, o el texto repartido en líneas.
        val lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString(" ") { it.toString() }?.takeIf { it.isNotBlank() }
        val text = body ?: lines ?: title?.takeIf { MovementParser.containsAmount(it) } ?: return

        val postedAt = sbn.postTime
        scope.launch {
            runCatching { processor.onNotification(packageName, title, text, postedAt) }
                .onFailure { Log.e(TAG, "No se pudo procesar el aviso de $packageName", it) }
        }
    }
}

private const val TAG = "Captura"

/** Recibe los SMS entrantes. Solo actúa si la fuente "SMS del banco" está activada. */
@AndroidEntryPoint
class SmsReceiver : BroadcastReceiver() {

    @Inject lateinit var processor: CaptureProcessor

    @Inject @AppScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull().orEmpty()
        if (messages.isEmpty()) return

        val sender = messages.first().originatingAddress
        val body = messages.joinToString("") { it.messageBody.orEmpty() }
        val receivedAt = System.currentTimeMillis()

        val pending = goAsync()
        scope.launch {
            try {
                processor.onSms(sender, body, receivedAt)
            } catch (_: Exception) {
                // Un SMS que no se pudo procesar no debe tumbar el receptor.
            } finally {
                pending.finish()
            }
        }
    }
}
