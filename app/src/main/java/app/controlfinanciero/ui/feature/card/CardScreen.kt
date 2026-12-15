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
import app.controlfinanciero.domain.Installments
import app.controlfinanciero.data.db.InstallmentPlanEntity
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.ui.designsystem.AppTextField
import app.controlfinanciero.ui.designsystem.TextAction
import app.controlfinanciero.ui.designsystem.ToggleRow
import app.controlfinanciero.ui.feature.editor.Stepper
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
    val schedule: List<CreditCard.Payment> = emptyList(),
    val people: List<AccountEntity> = emptyList(),
    val plans: List<PlanProgress> = emptyList(),
    val recent: List<TxRow> = emptyList(),
    /** Pagos a la tarjeta captados que siguen en "Por revisar". */
    val awaitingCents: Long = 0,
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
        val status = CreditCard.status(card, txs, today, now, plans = plans)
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
            schedule = CreditCard.payments(
                card, txs, today, now,
                owedNow = Ledger.balances(accounts, txs, now).filterKeys { id -> accounts.any { it.id == id && it.type == AccountType.PERSON } },
            ),
            people = accounts.filter { it.type == AccountType.PERSON && !it.archived },
            plans = CreditCard.planProgress(plans.filter { it.accountId == card.id }, txs, now)
                .sortedBy { it.remainingCents == 0L },
            recent = Ledger.rows(cardTxs.take(15), categories, accounts),
            awaitingCents = CreditCard.pendingPayments(card.id, txs),
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CardState())

    fun select(id: Long) { selectedId.value = id }

    fun deletePlan(planId: Long) = viewModelScope.launch { repository.deletePlan(planId) }

    fun updatePlan(plan: InstallmentPlanEntity, includeCharged: Boolean) = viewModelScope.launch { repository.updatePlan(plan, includeCharged) }
}

@Composable
fun CardScreen(onAddCard: () -> Unit, onEdit: (EditorRequest) -> Unit, viewModel: CardViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var planToDelete by remember { mutableStateOf<PlanProgress?>(null) }
    var planToEdit by remember { mutableStateOf<PlanProgress?>(null) }
    var showFinished by remember { mutableStateOf(false) }

    var simulating by remember { mutableStateOf(false) }
    if (simulating) InstallmentSimulator(onDismiss = { simulating = false })

    ScreenScaffold(
        title = "Tarjeta",
        help = "\"Te toca pagar\" es lo pendiente del último estado de cuenta. \"Próximos pagos\" suma lo registrado hasta hoy en cada periodo: sube si sigues comprando antes del cierre.\n\n" +
            "Si cargaste algo para otra persona (al anotar el gasto, sube \"Compartido entre\" y pon tu parte), cada pago muestra cuánto te devuelven y cuánto sale de tu bolsillo.\n\n" +
            "Toca una compra en cuotas para poner la cuota que cobra el banco (con intereses), cambiar el número de cuotas o indicar quién la debe.\n\n" +
            "Para traer consumos, comparte una captura de la app del banco con \"Registrar gasto\".",
    ) {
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
                    Text(Money.format(next?.cents ?: 0L), style = Type.moneyHero, color = colors.label, maxLines = 1)
                    if (next != null && next.othersCents > 0) {
                        Text(
                            text = "De tu bolsillo ${Money.format(next.ownCents)} · te devuelven ${Money.format(next.othersCents)}",
                            style = Type.subhead,
                            color = colors.positive,
                        )
                    }
                    if (next != null) {
                        val days = ChronoUnit.DAYS.between(LocalDate.now(), next.due)
                        Text(
                            text = when {
                                days < 0 -> "Venció el ${Dates.short(next.due)}"
                                days == 0L -> "Vence hoy"
                                else -> "Vence el ${Dates.short(next.due)} · en $days días"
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
                        // Como el banco: la línea usada incluye las cuotas que faltan cargarse, sin sus intereses.
                        val used = (limit - available).coerceIn(0, limit)
                        ProgressTrack(
                            fraction = used.toFloat() / limit,
                            color = if (used * 2 >= limit) colors.warning else colors.accent,
                        )
                        Spacer(Modifier.height(Spacing.sm))
                        Row {
                            Text(
                                text = "Línea usada ${Money.format(used)} de ${Money.formatRounded(limit)}",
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
                        state.awaitingCents > 0 && status.statementDueCents > 0 ->
                            "Hay un pago de ${Money.format(state.awaitingCents)} por revisar: confírmalo para que se descuente"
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
                    state.schedule.forEachIndexed { index, payment ->
                        val due = payment.due
                        val who = payment.others.keys.mapNotNull { id -> state.people.firstOrNull { it.id == id }?.name }
                        ListRow(
                            title = "Hasta el ${Dates.short(due)} ${due.year}",
                            subtitle = when {
                                // Lo cargado para otros: cuánto vuelve y cuánto sale del bolsillo propio.
                                payment.othersCents > 0 ->
                                    "Te devuelven ${Money.format(payment.othersCents)} (${who.joinToString(", ")}) · pones tú ${Money.format(payment.ownCents)}"
                                index == 0 && status.statementDueCents > 0 -> "Estado de cuenta ya cerrado"
                                else -> "Consumos y cuotas de ese periodo"
                            },
                            subtitleLines = 3,
                            trailing = { Text(Money.format(payment.cents), style = Type.money, color = colors.label) },
                            divider = index < state.schedule.lastIndex,
                        )
                    }
                }
                Footnote("Con lo registrado hasta hoy. No incluye seguros ni cargos del banco que no hayas anotado.")
            }
        }

        if (state.plans.isNotEmpty()) {
            item(key = "plans-header") { SectionHeader("Compras en cuotas") }
            item(key = "plans") {
                GroupCard(Modifier.gutter()) {
                    val finished = state.plans.count { it.remainingCents == 0L }
                    val visible = if (showFinished) state.plans else state.plans.filter { it.remainingCents > 0 }
                    visible.forEachIndexed { index, progress ->
                        val plan = progress.plan
                        ListRow(
                            title = plan.description,
                            subtitle = buildString {
                                append("${progress.chargedCount} de ${plan.installments} cuotas · ${Money.format(Installments.amounts(plan).first())} al mes")
                                progress.nextChargeDate?.let { append(" · próxima ${Dates.short(it)}") }
                                state.people.firstOrNull { it.id == plan.owedByAccountId }?.let { person ->
                                    append(if (plan.owedCents >= plan.totalCents) " · lo debe ${person.name}" else " · ${person.name} debe una parte")
                                }
                            },
                            subtitleLines = 3,
                            trailing = {
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(Money.format(progress.remainingCents), style = Type.money, color = colors.label)
                                    Text("de ${Money.formatRounded(plan.totalCents)}", style = Type.caption, color = colors.secondaryLabel)
                                }
                            },
                            divider = index < visible.lastIndex || finished > 0,
                            onClick = { planToEdit = progress },
                        )
                    }
                    if (finished > 0) {
                        TextAction(
                            text = if (showFinished) "Ocultar las terminadas" else if (finished == 1) "Ver 1 compra ya terminada" else "Ver $finished compras ya terminadas",
                            color = colors.secondaryLabel,
                        ) { showFinished = !showFinished }
                    }
                }
                Footnote("El monto es lo que falta por cargar. Toca una compra para corregirla.")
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

    planToEdit?.let { progress ->
        PlanSheet(
            progress = progress,
            people = state.people,
            onDismiss = { planToEdit = null },
            onSave = viewModel::updatePlan,
            onDelete = { planToDelete = progress },
        )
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

private fun plain(cents: Long): String = "%d.%02d".format(cents / 100, cents % 100)

/** Corrige una compra en cuotas: cuota real del banco, cuántas cuotas y para quién fue. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanSheet(
    progress: PlanProgress,
    people: List<AccountEntity>,
    onDismiss: () -> Unit,
    onSave: (InstallmentPlanEntity, Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val plan = progress.plan
    val colors = Ui.colors
    var description by remember { mutableStateOf(plan.description) }
    var count by remember { mutableStateOf(plan.installments) }
    var cuota by remember { mutableStateOf(plan.installmentCents?.let(::plain).orEmpty()) }
    var owedBy by remember { mutableStateOf(plan.owedByAccountId) }
    var ownPart by remember { mutableStateOf(if (plan.owedByAccountId != null && plan.owedCents < plan.totalCents) plain(plan.totalCents - plan.owedCents) else "") }
    var includeCharged by remember { mutableStateOf(false) }

    val cuotaCents = Money.parse(cuota)?.takeIf { it > 0 }
    val ownCents = (Money.parse(ownPart) ?: 0L).coerceIn(0, plan.totalCents)
    val edited = plan.copy(
        description = description.trim().ifEmpty { plan.description },
        installments = count,
        installmentCents = cuotaCents,
        owedByAccountId = owedBy,
        owedCents = if (owedBy == null) 0 else plan.totalCents - ownCents,
    )
    val perMonth = Installments.amounts(edited).first()
    val theirs = Installments.owedPart(perMonth, edited)

    AppSheet(onDismiss = onDismiss, title = "Compra en cuotas") { close ->
        AppTextField(description, { description = it.take(60) }, "Descripción")
        Spacer(Modifier.height(Spacing.md))
        GroupCard {
            ListRow(
                title = "Cuotas",
                subtitle = "Precio de la compra: ${Money.format(plan.totalCents)}",
                trailing = { Stepper(value = count, onChange = { count = it.coerceIn(progress.chargedCount.coerceAtLeast(1), 48) }) },
            )
        }
        Spacer(Modifier.height(Spacing.md))
        AppTextField(cuota, { cuota = it.take(10) }, "Cuota que cobra el banco (con intereses)", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
        Footnote(
            if (cuotaCents == null) "Sin la cuota del banco se usa el precio repartido en partes iguales: ${Money.format(perMonth)} al mes."
            else "En total pagarás ${Money.format(cuotaCents * count)}: ${Money.format((cuotaCents * count - plan.totalCents).coerceAtLeast(0))} de intereses.",
        )
        if (people.isNotEmpty()) {
            Text("¿La compra fue para otra persona?", style = Type.footnote, color = colors.secondaryLabel, modifier = Modifier.padding(top = Spacing.lg, bottom = Spacing.sm))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Chip("No, es mía", selected = owedBy == null) { owedBy = null }
                people.forEach { person -> Chip(person.name, selected = owedBy == person.id) { owedBy = person.id } }
            }
            if (owedBy != null) {
                Spacer(Modifier.height(Spacing.md))
                AppTextField(ownPart, { ownPart = it.take(10) }, "Mi parte del precio (vacío: todo lo debe)", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
                Footnote("Cada mes se le suman ${Money.format(theirs)} a lo que te debe, al cargarse la cuota. Tú pones ${Money.format(perMonth - theirs)}.")
            }
        }
        if (progress.chargedCount > 0) {
            Spacer(Modifier.height(Spacing.md))
            GroupCard {
                ToggleRow(
                    title = "Corregir también las ya cargadas",
                    subtitle = (if (progress.chargedCount == 1) "Rehace la cuota ya cargada" else "Rehace las ${progress.chargedCount} cuotas ya cargadas") +
                        " con estos datos. Sin esto solo cambian las que faltan.",
                    checked = includeCharged,
                    onCheckedChange = { includeCharged = it },
                )
            }
        }
        Spacer(Modifier.height(Spacing.xl))
        PrimaryButton("Guardar") {
            onSave(edited, includeCharged)
            close()
        }
        TextAction("Eliminar la compra y sus cuotas", color = colors.negative) {
            close()
            onDelete()
        }
    }
}
