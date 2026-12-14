package app.controlfinanciero.domain

import android.content.Context
import app.controlfinanciero.capture.CaptureHealth
import app.controlfinanciero.capture.CapturePermissions
import app.controlfinanciero.capture.CaptureProblem
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.update.UpdateStatus
import app.controlfinanciero.update.Updater
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Junta todo lo que hay que atender (datos, captura y actualización) en una sola lista de consejos. */
@Singleton
class AdviceSource @Inject constructor(
    @ApplicationContext private val context: Context,
    repository: FinanceRepository,
    settings: SettingsStore,
    private val updater: Updater,
) {
    private data class Capture(val off: Boolean = false, val problem: CaptureProblem? = null)

    private val capture = MutableStateFlow(Capture())

    val advice: Flow<List<Advice>> = combine(
        combine(repository.accounts, repository.categories, repository.transactions, ::Triple),
        combine(repository.budgets, combine(repository.bills, repository.goals, ::Pair), repository.unrecognizedCount, ::Triple),
        settings.settings,
        updater.status,
        capture,
    ) { (accounts, categories, txs), (budgets, billsAndGoals, unrecognized), settings, update, capture ->
        val (bills, goals) = billsAndGoals
        Advisor.advise(
            AdviceInput(
                today = LocalDate.now(),
                now = System.currentTimeMillis(),
                accounts = accounts,
                categories = categories,
                txs = txs,
                budgets = budgets,
                bills = bills,
                goals = goals,
                autoBackup = settings.autoBackup,
                lastBackupAt = settings.lastBackupAt,
                unrecognizedCount = unrecognized,
                captureOff = capture.off,
                captureProblem = capture.problem,
                updateVersion = when (update) {
                    UpdateStatus.None -> null
                    is UpdateStatus.Available -> update.info.versionName
                    is UpdateStatus.Downloading -> update.info.versionName
                    is UpdateStatus.Failed -> update.info.versionName
                },
                updateDetail = when (update) {
                    UpdateStatus.None -> ""
                    is UpdateStatus.Available -> update.info.notes.lineSequence().map { it.removePrefix("- ").trim() }.firstOrNull { it.isNotBlank() }
                        ?: "Toca para descargarla e instalarla."
                    is UpdateStatus.Downloading -> "Descargando… ${update.percent} %"
                    is UpdateStatus.Failed -> update.message
                },
            ),
        )
    }.flowOn(Dispatchers.Default)

    /** Vuelve a mirar el estado de la captura. Se llama cada vez que la pantalla queda al frente. */
    suspend fun refresh() {
        val off = !CapturePermissions.notificationAccessGranted(context)
        capture.value = capture.value.copy(off = off)
        // Recién abierta la app el lector puede estar aún reconectándose; se le da un momento.
        delay(4_000)
        capture.value = Capture(off, CaptureHealth.problem(context))
    }

    /** Descarga e instala la actualización disponible, si hay una y no se está bajando ya. */
    suspend fun installUpdate() {
        when (val status = updater.status.value) {
            is UpdateStatus.Available -> updater.install(status.info)
            is UpdateStatus.Failed -> updater.install(status.info)
            else -> Unit
        }
    }
}
