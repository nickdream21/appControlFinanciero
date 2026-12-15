package app.controlfinanciero.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.controlfinanciero.MainActivity
import app.controlfinanciero.R
import app.controlfinanciero.capture.CaptureActionReceiver
import app.controlfinanciero.capture.CaptureProblem
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.db.TxType
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class Notifier @Inject constructor(@ApplicationContext private val context: Context) {

    fun createChannels() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_CAPTURE, context.getString(R.string.channel_capture), NotificationManager.IMPORTANCE_LOW),
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDERS, context.getString(R.string.channel_reminders), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /**
     * [suggestions] son categorías (id y nombre) que se ofrecen como botones para confirmar el
     * movimiento [txId] sin abrir la app; Android muestra hasta tres.
     */
    fun movementCaptured(type: TxType, amountCents: Long, detail: String, txId: Long = 0, suggestions: List<Pair<Long, String>> = emptyList()) {
        val label = when (type) {
            TxType.INCOME -> "Ingreso"
            TxType.EXPENSE -> "Gasto"
            TxType.TRANSFER -> "Movimiento"
        }
        val actions = suggestions.take(3).map { (categoryId, name) ->
            val intent = Intent(context, CaptureActionReceiver::class.java)
                .putExtra(CaptureActionReceiver.EXTRA_TX, txId)
                .putExtra(CaptureActionReceiver.EXTRA_CATEGORY, categoryId)
            val pending = PendingIntent.getBroadcast(
                context, categoryId.toInt(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            NotificationCompat.Action(0, name, pending)
        }
        post(
            id = ID_CAPTURE,
            channel = CHANNEL_CAPTURE,
            title = "$label detectado: ${Money.format(amountCents)}",
            text = if (actions.isEmpty()) "$detail · Toca para revisarlo" else "$detail · Elige la categoría para confirmarlo",
            destination = DESTINATION_INBOX,
            actions = actions,
        )
    }

    fun cardPaymentDue(cardId: Long, cardName: String, amountCents: Long, daysLeft: Long, othersCents: Long = 0) {
        val whenText = when (daysLeft) {
            0L -> "vence hoy"
            1L -> "vence mañana"
            else -> "vence en $daysLeft días"
        }
        post(
            id = ID_REMINDER_BASE + (cardId % 1000).toInt(),
            channel = CHANNEL_REMINDERS,
            title = "Pago de $cardName $whenText",
            text = "Tienes ${Money.format(amountCents)} por pagar de tu último estado de cuenta." +
                // Lo cargado para otros: buen momento para cobrarles.
                if (othersCents > 0) " De eso te deben devolver ${Money.format(othersCents)}: cóbralo desde Deudas." else "",
            destination = DESTINATION_CARD,
        )
    }

    /** [month] ("2026-12") es el mes del vencimiento: el botón "Ya lo pagué" lo marca pagado sin abrir la app. */
    fun billDue(billId: Long, name: String, amountCents: Long?, daysLeft: Long, month: String) {
        val intent = Intent(context, CaptureActionReceiver::class.java)
            .putExtra(CaptureActionReceiver.EXTRA_BILL, billId)
            .putExtra(CaptureActionReceiver.EXTRA_MONTH, month)
        val paid = PendingIntent.getBroadcast(
            context, billNotificationId(billId), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val whenText = when (daysLeft) {
            0L -> "vence hoy"
            1L -> "vence mañana"
            else -> "vence en $daysLeft días"
        }
        post(
            id = billNotificationId(billId),
            channel = CHANNEL_REMINDERS,
            title = "$name $whenText",
            text = (amountCents?.let { "Son ${Money.format(it)}. " } ?: "") + "Aún no registras el pago. Toca para anotarlo.",
            destination = DESTINATION_BILLS,
            actions = listOf(NotificationCompat.Action(0, "Ya lo pagué", paid)),
        )
    }

    fun incomeExpected(billId: Long, name: String, amountCents: Long?) {
        post(
            id = ID_BILL_BASE + (billId % 1000).toInt(),
            channel = CHANNEL_REMINDERS,
            title = "¿Ya te pagaron $name?",
            text = (amountCents?.let { "Hoy se esperan ${Money.format(it)}. " } ?: "") + "Si ya entró, regístralo para saber cuánto puedes gastar.",
            destination = DESTINATION_BILLS,
        )
    }

    fun compareBalances() {
        post(
            id = ID_COMPARE,
            channel = CHANNEL_REMINDERS,
            title = "Compara tus saldos",
            text = "Mira cuánto dicen tu banco y tu billetera y revisa que la app diga lo mismo. Si falta o sobra algo, te pregunto qué fue.",
            destination = DESTINATION_ACCOUNTS,
        )
    }

    fun updateAvailable(versionName: String) {
        post(
            id = ID_UPDATE,
            channel = CHANNEL_REMINDERS,
            title = "Hay una actualización de Control Financiero",
            text = "Versión $versionName lista para instalar. Toca para abrir la app y actualizar.",
            destination = DESTINATION_UPDATE,
        )
    }

    fun captureDown(problem: CaptureProblem) {
        post(ID_CAPTURE_DOWN, CHANNEL_REMINDERS, problem.title, problem.detail, DESTINATION_CAPTURE)
    }

    fun budgetReached(categoryId: Long, category: String, level: Int, spentCents: Long, limitCents: Long) {
        post(
            id = ID_BUDGET_BASE + (categoryId % 1000).toInt(),
            channel = CHANNEL_REMINDERS,
            title = if (level >= 100) "Te pasaste del presupuesto de $category" else "Vas en el 80 % del presupuesto de $category",
            text = "Llevas ${Money.format(spentCents)} de ${Money.format(limitCents)} este mes.",
            destination = DESTINATION_BUDGETS,
        )
    }

    fun weeklySummary(text: String) {
        post(ID_WEEKLY, CHANNEL_REMINDERS, "Tu semana en gastos", text, DESTINATION_ANALYTICS)
    }

    fun backupStale(days: Long?) {
        post(
            id = ID_BACKUP,
            channel = CHANNEL_REMINDERS,
            title = "Tu respaldo automático no se está haciendo",
            text = (if (days == null) "Todavía no se pudo crear la primera copia." else "La última copia es de hace $days días.") +
                " Abre Ajustes > Respaldo para revisarlo.",
            destination = DESTINATION_SETTINGS,
        )
    }

    private fun post(
        id: Int,
        channel: String,
        title: String,
        text: String,
        destination: String,
        actions: List<NotificationCompat.Action> = emptyList(),
    ) {
        if (!canNotify()) return
        val intent = Intent(context, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_DESTINATION, destination)
        val pending = PendingIntent.getActivity(
            context,
            destination.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_money)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .apply { actions.forEach(::addAction) }
            .build()
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
            // El permiso se revocó entre la comprobación y el envío.
        }
    }

    companion object {
        const val EXTRA_DESTINATION = "destination"
        const val DESTINATION_INBOX = "inbox"
        const val DESTINATION_CARD = "card"
        const val DESTINATION_SETTINGS = "settings"
        const val DESTINATION_IMPORT = "import"
        const val DESTINATION_CAPTURE = "capture"
        const val DESTINATION_BUDGETS = "budgets"
        const val DESTINATION_ANALYTICS = "analytics"
        const val DESTINATION_BILLS = "bills"
        const val DESTINATION_UPDATE = "update"
        const val DESTINATION_ACCOUNTS = "accounts"
        private const val ID_COMPARE = 1007
        private const val ID_UPDATE = 1006
        private const val ID_BILL_BASE = 5000
        fun billNotificationId(billId: Long): Int = ID_BILL_BASE + (billId % 1000).toInt()
        private const val ID_CAPTURE_DOWN = 1003
        private const val ID_WEEKLY = 1004
        private const val ID_BUDGET_BASE = 3000
        private const val ID_BACKUP = 1002
        private const val CHANNEL_CAPTURE = "capture"
        private const val CHANNEL_REMINDERS = "reminders"
        const val ID_CAPTURE = 1001
        const val DESTINATION_NEW_EXPENSE = "new_expense"
        private const val ID_REMINDER_BASE = 2000
    }
}
