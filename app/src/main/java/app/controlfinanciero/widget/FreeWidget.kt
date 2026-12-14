package app.controlfinanciero.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.controlfinanciero.MainActivity
import app.controlfinanciero.R
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.data.db.AppDatabase
import app.controlfinanciero.di.AppScope
import app.controlfinanciero.domain.CategoryTree
import app.controlfinanciero.domain.Freedom
import app.controlfinanciero.domain.FreedomSummary
import app.controlfinanciero.notify.Notifier
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Widget de pantalla de inicio: "Libre para gastar" y un botón "+ Gasto" que abre el formulario.
 * Con el bloqueo al abrir activado no muestra montos: la pantalla de inicio la ve cualquiera.
 */
class FreeWidget : AppWidgetProvider() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies {
        fun database(): AppDatabase
        fun settings(): SettingsStore

        @AppScope fun scope(): CoroutineScope
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        val deps = EntryPointAccessors.fromApplication(context.applicationContext, Dependencies::class.java)
        deps.scope().launch {
            try {
                refresh(context.applicationContext)
            } catch (_: Exception) {
                // Sin datos todavía (primera vez): queda el diseño inicial.
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** Texto del widget; null en [amount] cuando no se deben mostrar montos. */
        fun texts(freedom: FreedomSummary, locked: Boolean): Pair<String, String> = when {
            locked -> "S/ •••" to "Abre la app para verlo"
            freedom.freeCents < 0 -> Money.format(freedom.freeCents) to "Te faltan para lo comprometido"
            else -> Money.format(freedom.freeCents) to
                "${Money.format(freedom.perDayCents)} por día hasta " + if (freedom.untilIsIncome) "el ${Dates.short(freedom.until)}" else "fin de mes"
        }

        /** Vuelve a calcular y pinta todos los widgets puestos. No hace nada si no hay ninguno. */
        suspend fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, FreeWidget::class.java))
            if (ids.isEmpty()) return
            val deps = EntryPointAccessors.fromApplication(context, Dependencies::class.java)
            val db = deps.database()
            val categories = db.categoryDao().getAll()
            val freedom = Freedom.compute(
                db.accountDao().getAll(), db.transactionDao().getAll(), db.billDao().getAll(),
                CategoryTree.parents(categories), LocalDate.now(), System.currentTimeMillis(),
                goalsCents = db.goalDao().getAll().sumOf { it.savedCents },
            )
            val (amount, detail) = texts(freedom, locked = deps.settings().settings.first().biometricLock)

            val views = RemoteViews(context.packageName, R.layout.widget_free)
            views.setTextViewText(R.id.widget_amount, amount)
            views.setTextViewText(R.id.widget_detail, detail)
            views.setOnClickPendingIntent(R.id.widget_root, open(context, null))
            views.setOnClickPendingIntent(R.id.widget_add, open(context, Notifier.DESTINATION_NEW_EXPENSE))
            manager.updateAppWidget(ids, views)
        }

        private fun open(context: Context, destination: String?): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (destination != null) intent.putExtra(Notifier.EXTRA_DESTINATION, destination)
            return PendingIntent.getActivity(
                context, ("widget" + destination).hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
