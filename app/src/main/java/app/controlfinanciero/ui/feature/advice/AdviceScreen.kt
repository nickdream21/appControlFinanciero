package app.controlfinanciero.ui.feature.advice

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.domain.Advice
import app.controlfinanciero.domain.AdviceKind
import app.controlfinanciero.domain.AdviceTarget
import app.controlfinanciero.domain.AdviceSource
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import app.controlfinanciero.ui.designsystem.EmptyState
import app.controlfinanciero.ui.designsystem.Footnote
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.IconBadge
import app.controlfinanciero.ui.designsystem.ListRow
import app.controlfinanciero.ui.designsystem.ScreenScaffold
import app.controlfinanciero.ui.designsystem.SectionHeader
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.gutter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class AdviceViewModel @Inject constructor(private val source: AdviceSource) : ViewModel() {
    /** null mientras carga. */
    val advice: StateFlow<List<Advice>?> = source.advice.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun refresh(): Job = viewModelScope.launch { source.refresh() }
    fun installUpdate() = viewModelScope.launch { source.installUpdate() }
}

@Composable
fun AdviceBadge(kind: AdviceKind) {
    val colors = Ui.colors
    when (kind) {
        AdviceKind.PAY -> IconBadge(Icons.Rounded.Payments, colors.negative)
        AdviceKind.AVOID -> IconBadge(Icons.Rounded.WarningAmber, colors.warning)
        AdviceKind.DO -> IconBadge(Icons.Rounded.Lightbulb, colors.accent)
    }
}

@Composable
fun AdviceRows(list: List<Advice>, onOpen: (AdviceTarget) -> Unit, detailLines: Int = 2) {
    list.forEachIndexed { index, advice ->
        ListRow(
            title = advice.title,
            subtitle = advice.detail,
            titleLines = if (detailLines > 1) 2 else 1,
            subtitleLines = detailLines,
            leading = { AdviceBadge(advice.kind) },
            showChevron = true,
            divider = index < list.lastIndex,
            onClick = { onOpen(advice.target) },
        )
    }
}

@Composable
fun AdviceScreen(onBack: () -> Unit, onOpen: (AdviceTarget) -> Unit, viewModel: AdviceViewModel = hiltViewModel()) {
    val advice by viewModel.advice.collectAsStateWithLifecycle()
    val list = advice
    LifecycleResumeEffect(Unit) {
        val job = viewModel.refresh()
        onPauseOrDispose { job.cancel() }
    }
    val open: (AdviceTarget) -> Unit = { if (it == AdviceTarget.UPDATE) viewModel.installUpdate() else onOpen(it) }

    ScreenScaffold(title = "Consejos", onBack = onBack) {
        if (list != null && list.isEmpty()) {
            item(key = "empty") {
                EmptyState(Icons.Rounded.CheckCircle, "Todo en orden", "No hay nada urgente que pagar ni que corregir con lo que tienes registrado.")
            }
        }
        if (list != null) {
            listOf(
                AdviceKind.PAY to "Qué pagar",
                AdviceKind.AVOID to "Qué evitar",
                AdviceKind.DO to "Qué hacer",
            ).forEach { (kind, label) ->
                val ofKind = list.filter { it.kind == kind }
                if (ofKind.isNotEmpty()) {
                    item(key = "header-$kind") { SectionHeader(label) }
                    item(key = "list-$kind") { GroupCard(Modifier.gutter()) { AdviceRows(ofKind, open, detailLines = 6) } }
                }
            }
            item(key = "note") {
                Footnote("Se calculan en tu celular con lo que tienes registrado. Son pautas generales de orden, no asesoría financiera.")
            }
        }
    }
}
