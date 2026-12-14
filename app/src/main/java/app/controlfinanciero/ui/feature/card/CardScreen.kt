package app.controlfinanciero.ui.feature.card

import androidx.compose.ui.text.input.KeyboardType
import app.controlfinanciero.ui.designsystem.TextAction
import app.controlfinanciero.ui.designsystem.AppTextField
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.domain.Insights
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.CardStatus
import app.controlfinanciero.domain.CreditCard
import app.controlfinanciero.domain.Ledger
import app.controlfinanciero.domain.PlanProgress
import app.controlfinanciero.domain.TxRow
import app.controlfinanciero.ui.designsystem.Chip
import app.controlfinanciero.ui.designsystem.EmptyState
import app.controlfinanciero.ui.designsystem.Footnote
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.ListRow
import app.controlfinanciero.ui.designsystem.PrimaryButton
import app.controlfinanciero.ui.designsystem.ProgressTrack
import app.controlfinanciero.ui.designsystem.ScreenScaffold
import app.controlfinanciero.ui.designsystem.SectionHeader
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.TxRowItem
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.gutter
import app.controlfinanciero.ui.feature.editor.EditorRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import javax.inject.Inject

data class CardState(
    val loading: Boolean = true,
    val cards: List<AccountEntity> = emptyList(),
    val card: AccountEntity? = null,
    val status: CardStatus? = null,
    val daysToDue: Long = 0,
    val schedule: List<Pair<LocalDate, Long>> = emptyList(),
    val plans: List<PlanProgress> = emptyList(),
    val recent: List<TxRow> = emptyList(),
)

@HiltViewModel
class CardViewModel @Inject constructor(private val repository: FinanceRepository) : ViewModel() {
    private val selectedId = MutableStateFlow<Long?>(null)

    val state: StateFlow<CardState> = combine(
        repository.accounts,
        repository.categories,
        repository.transactions,
        repository.plans,
        selectedId,
    ) { accounts, categories, txs, plans, selectedId ->
        val cards = accounts.filter { it.type == AccountType.CREDIT_CARD && !it.archived }
        val card = cards.firstOrNull { it.id == selectedId } ?: cards.firstOrNull()
            ?: return@combine CardState(loading = false)
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val status = CreditCard.status(card, txs, today, now)
        val cardTxs = txs.filter {
            it.status == TxStatus.CONFIRMED && it.occurredAt <= now &&
                (it.accountId == card.id || (it.type == TxType.TRANSFER && it.toAccountId == card.id))
        }
        CardState(
            loading = false,
            cards = cards,
            card = card,
            status = status,
            daysToDue = ChronoUnit.DAYS.between(today, status.cycle.dueDate),
            schedule = CreditCard.paymentSchedule(card, txs, today, now),
            plans = CreditCard.planProgress(plans.filter { it.accountId == card.id }, txs, now)
                .sortedBy { it.remainingCents == 0L },
            recent = Ledger.rows(cardTxs.take(15), categories, accounts),
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CardState())

    fun select(id: Long) { selectedId.value = id }

    fun deletePlan(planId: Long) = viewModelScope.launch { repository.deletePlan(planId) }
}

@Composable
fun CardScreen(onAddCard: () -> Unit, onEdit: (EditorRequest) -> Unit, viewModel: CardViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var planToDelete by remember { mutableStateOf<PlanProgress?>(null) }

    var simulating by remember { mutableStateOf(false) }
    if (simulating) InstallmentSimulator(onDismiss = { simulating = false })

    ScreenScaffold(title = "Tarjeta") {
        val card = state.card
        val status = state.status
        if (card == null || status == null) {
            if (!state.loading) {
                item(key = "empty") {
                    EmptyState(
                        icon = Icons.Rounded.CreditCard,
                        title = "Agrega tu tarjeta de crédito",
                        message = "Con el día de cierre y de pago, la app te dice cuánto debes, cuánto pagar y qué cuotas vienen.",
                        actionLabel = "Agregar tarjeta",
                        onAction = onAddCard,
                    )
                }
            }
            return@ScreenScaffold
        }

        if (state.cards.size > 1) {
            item(key = "picker") {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()).gutter().padding(bottom = Spacing.md),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    state.cards.forEach { Chip(it.name, selected = it.id == card.id) { viewModel.select(it.id) } }
                }
            }
        }

        item(key = "debt") {
            // Tres cifras: lo que toca pagar ahora, lo que viene en cuotas y cuánta línea está usada.
            val next = state.schedule.firstOrNull()
            GroupCard(Modifier.gutter()) {
                Column(Modifier.padding(Spacing.xl)) {
                    Text(if (next != null) "Te toca pagar" else "Nada por pagar en ${card.name}", style = Type.subhead, color = colors.secondaryLabel)
                    Text(Money.format(next?.second ?: 0L), style = Type.moneyHero, color = colors.label, maxLines = 1)
                    if (next != null) {
                        val days = ChronoUnit.DAYS.between(LocalDate.now(), next.first)
                        Text(
                            text = when {
                                days < 0 -> "Venció el ${Dates.short(next.first)}"
                                days == 0L -> "Vence hoy"
                                else -> "Vence el ${Dates.short(next.first)} · en $days días"
                            } + if (status.statementDueCents > 0) "" else " · sube si sigues comprando antes del cierre",
                            style = Type.footnote,
                            color = if (days <= 3 && status.statementDueCents > 0) colors.warning else colors.secondaryLabel,
                        )
                    }
                    Spacer(Modifier.height(Spacing.lg))
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
                        Column(Modifier.weight(1f)) {
                            Text("En cuotas futuras", style = Type.footnote, color = colors.secondaryLabel)
                            Text(Money.format(status.futureInstallmentsCents), style = Type.moneySmall, color = colors.label, maxLines = 1)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Deuda de hoy", style = Type.footnote, color = colors.secondaryLabel)
                            Text(Money.format(status.debtCents), style = Type.moneySmall, color = colors.label, maxLines = 1)
                        }
                    }
                    val limit = card.creditLimitCents
                    val available = status.availableCents
                    if (limit != null && limit > 0 && available != null) {
                        Spacer(Modifier.height(Spacing.lg))
                        // La línea usada es la deuda de hoy; las cuotas futuras solo restan de lo que queda para comprar.
                        ProgressTrack(
                            fraction = status.debtCents.toFloat() / limit,
                            color = if (status.debtCents * 2 >= limit) colors.warning else colors.accent,
                        )
                        Spacer(Modifier.height(Spacing.sm))
                        Row {
                            Text(
                                text = "Línea usada ${status.debtCents * 100 / limit} % de ${Money.formatRounded(limit)}",
                                style = Type.footnote,
                                color = colors.secondaryLabel,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = "Para comprar ${Money.format(available.coerceAtLeast(0))}",
                                style = Type.footnote,
                                color = if (available <= 0) colors.negative else colors.secondaryLabel,
                            )
                        }
                    }
                }
            }
        }

        item(key = "statement") {
            val dueColor = when {
                status.statementDueCents <= 0 -> colors.secondaryLabel
                state.daysToDue < 0 -> colors.negative
                state.daysToDue <= 3 -> colors.warning
                else -> colors.secondaryLabel
            }
            GroupCard(Modifier.gutter().padding(top = Spacing.md)) {
                ListRow(
                    title = "Por pagar del último estado",
                    subtitle = when {
                        status.statementDueCents <= 0 -> "Nada pendiente del cierre del ${Dates.short(status.cycle.lastClosing)}"
                        state.daysToDue < 0 -> "Venció el ${Dates.short(status.cycle.dueDate)}"
                        state.daysToDue == 0L -> "Vence hoy"
                        state.daysToDue == 1L -> "Vence mañana"
                        else -> "Vence el ${Dates.short(status.cycle.dueDate)} (en ${state.daysToDue} días)"
                    },
                    trailing = { Text(Money.format(status.statementDueCents), style = Type.money, color = dueColor) },
                    divider = true,
                )
                ListRow(
                    title = "Consumos de este periodo",
                    subtitle = "Del ${Dates.short(status.cycle.start)} al ${Dates.short(status.cycle.nextClosing)}, aún sin facturar",
                    trailing = { Text(Money.format(status.currentCycleCents), style = Type.money, color = colors.label) },
                    divider = true,
                )
                ListRow(
                    title = "Cuotas por cargar",
                    subtitle = "Ya comprometidas en los próximos meses",
                    trailing = { Text(Money.format(status.futureInstallmentsCents), style = Type.money, color = colors.label) },
                )
            }
        }

        item(key = "actions") {
            Row(Modifier.gutter().padding(top = Spacing.md), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                PrimaryButton("Registrar pago", Modifier.weight(1f)) {
                    onEdit(
                        EditorRequest(
                            type = TxType.TRANSFER,
                            toAccountId = card.id,
                            amountCents = status.statementDueCents.takeIf { it > 0 } ?: status.debtCents,
                        ),
                    )
                }
                PrimaryButton("Nuevo consumo", Modifier.weight(1f), color = colors.label.copy(alpha = 0.82f)) {
                    onEdit(EditorRequest(type = TxType.EXPENSE, accountId = card.id))
                }
            }
        }

        item(key = "simulate") {
            TextAction("Simular una compra en cuotas", Modifier.gutter()) { simulating = true }
        }

        if (state.schedule.isNotEmpty()) {
            item(key = "schedule-header") { SectionHeader("Próximos pagos") }
            item(key = "schedule") {
                GroupCard(Modifier.gutter()) {
                    state.schedule.forEachIndexed { index, (due, cents) ->
                        ListRow(
                            title = "Hasta el ${Dates.short(due)} ${due.year}",
                            subtitle = if (index == 0 && status.statementDueCents > 0) "Estado de cuenta ya cerrado" else "Consumos y cuotas de ese periodo",
                            trailing = { Text(Money.format(cents), style = Type.money, color = colors.label) },
                            divider = index < state.schedule.lastIndex,
                        )
                    }
                }
                Footnote("Con lo registrado hasta hoy: sube si sigues comprando antes del cierre. No incluye intereses ni seguros del banco. Para traer consumos, comparte una captura de la app del banco con \"Registrar gasto\".")
            }
        }

        if (state.plans.isNotEmpty()) {
            item(key = "plans-header") { SectionHeader("Compras en cuotas") }
            item(key = "plans") {
                GroupCard(Modifier.gutter()) {
                    state.plans.forEachIndexed { index, progress ->
                        val plan = progress.plan
                        ListRow(
                            title = plan.description,
                            subtitle = buildString {
                                append("${progress.chargedCount} de ${plan.installments} cuotas cargadas")
                                progress.nextChargeDate?.let { append(" · próxima ${Dates.short(it)}") }
                            },
                            trailing = {
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(Money.format(progress.remainingCents), style = Type.money, color = colors.label)
                                    Text("de ${Money.formatRounded(plan.totalCents)}", style = Type.caption, color = colors.secondaryLabel)
                                }
                            },
                            divider = index < state.plans.lastIndex,
                            onClick = { planToDelete = progress },
                        )
                    }
                }
                Footnote("El monto es lo que falta por cargar. Toca una compra para eliminarla con todas sus cuotas.")
            }
        }

        item(key = "recent-header") { SectionHeader("Movimientos de la tarjeta") }
        item(key = "recent") {
            GroupCard(Modifier.gutter()) {
                if (state.recent.isEmpty()) {
                    Text(
                        text = "Aún no hay consumos ni pagos registrados.",
                        style = Type.subhead,
                        color = colors.secondaryLabel,
                        modifier = Modifier.padding(Spacing.lg),
                    )
                } else {
                    state.recent.forEachIndexed { index, row ->
                        TxRowItem(row, divider = index < state.recent.lastIndex) { onEdit(EditorRequest(txId = row.tx.id)) }
                    }
                }
            }
        }
    }

    planToDelete?.let { progress ->
        AlertDialog(
            onDismissRequest = { planToDelete = null },
            title = { Text("¿Eliminar la compra en cuotas?") },
            text = {
                Text("Se borrarán las ${progress.plan.installments} cuotas de \"${progress.plan.description}\", incluidas las ya cargadas. No se puede deshacer.")
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deletePlan(progress.plan.id)
                    planToDelete = null
                }) { Text("Eliminar", color = colors.negative) }
            },
            dismissButton = { TextButton(onClick = { planToDelete = null }) { Text("Cancelar") } },
        )
    }
}

/** Cuánto sale de verdad una compra en cuotas: cuota mensual, total e intereses. */
@Composable
private fun InstallmentSimulator(onDismiss: () -> Unit) {
    val colors = Ui.colors
    var amount by remember { mutableStateOf("") }
    var rate by remember { mutableStateOf("") }
    var count by remember { mutableStateOf(6) }
    val cents = Money.parse(amount)
    val tea = rate.replace(',', '.').toDoubleOrNull() ?: 0.0

    AppSheet(onDismiss = onDismiss, title = "Simular cuotas") {
        AppTextField(amount, { amount = it }, "Precio de la compra", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
        Spacer(Modifier.height(Spacing.md))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            listOf(2, 3, 6, 12, 18, 24, 36).forEach { option ->
                Chip("$option cuotas", selected = count == option) { count = option }
            }
        }
        Spacer(Modifier.height(Spacing.md))
        AppTextField(rate, { rate = it.take(6) }, "Tasa anual (TEA) en % · 0 si es sin intereses", keyboardType = KeyboardType.Decimal)
        Footnote("La TEA figura en el estado de cuenta de la tarjeta o en el voucher de la compra.")

        if (cents != null && cents > 0) {
            val quote = Insights.installments(cents, count, tea)
            Spacer(Modifier.height(Spacing.lg))
            GroupCard {
                ListRow(
                    title = "Cuota mensual",
                    subtitle = "Durante $count meses, se resta de lo libre cada mes",
                    trailing = { Text(Money.format(quote.monthlyCents), style = Type.money, color = colors.label) },
                    divider = true,
                )
                ListRow(
                    title = "Pagas en total",
                    trailing = { Text(Money.format(quote.totalCents), style = Type.money, color = colors.label) },
                    divider = true,
                )
                ListRow(
                    title = "Intereses",
                    subtitle = if (quote.interestCents > 0) "${quote.interestCents * 100 / cents}% más que al contado" else "Sin intereses",
                    trailing = {
                        Text(Money.format(quote.interestCents), style = Type.money, color = if (quote.interestCents > 0) colors.negative else colors.positive)
                    },
                )
            }
        }
        Spacer(Modifier.height(Spacing.lg))
    }
}
