package app.controlfinanciero.ui.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.capture.CaptureHealth
import app.controlfinanciero.capture.CapturePermissions
import app.controlfinanciero.capture.CaptureProblem
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.domain.CardStatus
import app.controlfinanciero.domain.CategorySpend
import app.controlfinanciero.domain.CreditCard
import app.controlfinanciero.domain.Ledger
import app.controlfinanciero.domain.Freedom
import app.controlfinanciero.domain.FreedomSummary
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.domain.TripSummary
import app.controlfinanciero.domain.Trips
import app.controlfinanciero.domain.TxRow
import app.controlfinanciero.ui.designsystem.AppIcons
import app.controlfinanciero.ui.designsystem.EmptyState
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.IconBadge
import app.controlfinanciero.ui.designsystem.ListRow
import app.controlfinanciero.ui.designsystem.ProgressTrack
import app.controlfinanciero.ui.designsystem.ScreenScaffold
import app.controlfinanciero.ui.designsystem.SectionHeader
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.TxRowItem
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.gutter
import app.controlfinanciero.data.AppSettings
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.TripEntity
import app.controlfinanciero.domain.Advice
import app.controlfinanciero.domain.AdviceInput
import app.controlfinanciero.domain.AdviceTarget
import app.controlfinanciero.domain.AdviceSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.Job
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.update.UpdateInfo
import app.controlfinanciero.update.UpdateStatus
import app.controlfinanciero.update.Updater
import kotlinx.coroutines.launch
import app.controlfinanciero.domain.BillStatus
import app.controlfinanciero.ui.feature.advice.AdviceRows
import app.controlfinanciero.domain.Bills
import app.controlfinanciero.domain.CategoryTree
import app.controlfinanciero.ui.feature.bills.BillBadge
import app.controlfinanciero.ui.feature.bills.billStatusText
import app.controlfinanciero.ui.feature.editor.EditorRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import javax.inject.Inject

data class AccountBalance(val account: AccountEntity, val balanceCents: Long)

data class HomeState(
    val loading: Boolean = true,
    val month: YearMonth = YearMonth.now(),
    val availableCents: Long = 0,
    /** Lo que otras personas le deben al usuario. */
    val owedToMeCents: Long = 0,
    /** Lo que el usuario debe a otras personas; suele estar dentro del disponible. */
    val iOweCents: Long = 0,
    val incomeCents: Long = 0,
    val expenseCents: Long = 0,
    val budgetLimitCents: Long = 0,
    val budgetSpentCents: Long = 0,
    val budgetWorst: String? = null,
    val accounts: List<AccountBalance> = emptyList(),
    val cards: List<Pair<AccountEntity, CardStatus>> = emptyList(),
    val recent: List<TxRow> = emptyList(),
    /** Viaje en curso hoy, con lo gastado hasta ahora. */
    val activeTrip: TripSummary? = null,
    /** Pagos fijos del mes, pendientes primero. */
    val bills: List<BillStatus> = emptyList(),
    /** Lo disponible menos lo ya comprometido, con su desglose. */
    val freedom: FreedomSummary? = null,
    val goals: List<app.controlfinanciero.data.db.GoalEntity> = emptyList(),
    /** Consejos, del más urgente al menos. */
    val advice: List<Advice> = emptyList(),
)

@HiltViewModel
class HomeViewModel @Inject constructor(repository: FinanceRepository, private val adviceSource: AdviceSource) : ViewModel() {

    fun refreshAdvice(): Job = viewModelScope.launch { adviceSource.refresh() }
    fun installUpdate() = viewModelScope.launch { adviceSource.installUpdate() }

    val state: StateFlow<HomeState> = combine(
        combine(repository.accounts, repository.categories, repository.transactions, ::Triple),
        repository.budgets,
        repository.trips,
        combine(repository.bills, repository.goals, ::Pair),
        adviceSource.advice,
    ) { (accounts, categories, txs), budgets, trips, (bills, goals), advice ->
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val month = YearMonth.from(today)
        val active = accounts.filter { !it.archived }
        val balances = Ledger.balances(accounts, txs, now)
        val parents = CategoryTree.parents(categories)
        val summary = Ledger.monthSummary(txs, month, parents = parents)
        val people = active.filter { it.type == AccountType.PERSON }.map { balances[it.id] ?: 0L }

        HomeState(
            loading = false,
            month = month,
            availableCents = active.filter { it.type.holdsMoney }.sumOf { balances[it.id] ?: 0L },
            owedToMeCents = people.filter { it > 0 }.sum(),
            iOweCents = -people.filter { it < 0 }.sum(),
            incomeCents = summary.incomeCents,
            expenseCents = summary.expenseCents,
            bills = Bills.statuses(bills, txs, parents, today),
            freedom = Freedom.compute(accounts, txs, bills, parents, today, now, goalsCents = goals.sumOf { it.savedCents }),
            goals = goals,
            advice = advice,
            activeTrip = Trips.tripOn(today.toEpochDay(), trips)?.let { Trips.summary(it, txs) },
            budgetLimitCents = budgets.sumOf { it.limitCents },
            budgetSpentCents = budgets.sumOf { summary.byCategory[it.categoryId] ?: 0L },
            // El promedio esconde el problema: una categoría puede ir al 150 % con el total al 60 %.
            budgetWorst = budgets
                .map { it to (summary.byCategory[it.categoryId] ?: 0L) - it.limitCents }
                .filter { (_, over) -> over > 0 }
                .maxByOrNull { (_, over) -> over }
                ?.let { (budget, over) -> categories.firstOrNull { it.id == budget.categoryId }?.let { "${it.name}: te pasaste por ${Money.format(over)}" } },
            accounts = active.filter { it.type.holdsMoney }.map { AccountBalance(it, balances[it.id] ?: 0L) },
            cards = active.filter { it.type == AccountType.CREDIT_CARD }.map { it to CreditCard.status(it, txs, today, now) },
            recent = Ledger.rows(
                txs.asSequence().filter { it.occurredAt <= now && it.status == TxStatus.CONFIRMED }.take(3).toList(),
                categories,
                accounts,
            ),
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())
}

@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit,
    onOpenBudgets: () -> Unit,
    onOpenBills: () -> Unit,
    onOpenPeople: () -> Unit,
    onOpenGoals: () -> Unit,
    onOpenAdvice: () -> Unit,
    onOpenAdviceTarget: (AdviceTarget) -> Unit,
    onOpenTransactions: () -> Unit,
    onOpenCard: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenTrip: (Long) -> Unit,
    onEdit: (EditorRequest) -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var showFreedom by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        val job = viewModel.refreshAdvice()
        onPauseOrDispose { job.cancel() }
    }

    ScreenScaffold(
        title = "Resumen",
        actions = {
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Settings, contentDescription = "Ajustes", tint = colors.accent)
            }
        },
    ) {
        item(key = "hero") {
            GroupCard(Modifier.gutter()) {
                Column(
                    Modifier
                        .clickable(role = Role.Button, onClickLabel = "Ver el desglose") { showFreedom = true }
                        .padding(horizontal = Spacing.xl, vertical = Spacing.lg),
                ) {
                    val freedom = state.freedom
                    val free = freedom?.freeCents ?: state.availableCents
                    Text("Libre para gastar", style = Type.subhead, color = colors.secondaryLabel)
                    Text(
                        text = Money.format(free),
                        style = Type.moneyHero,
                        color = if (free < 0) colors.negative else colors.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (freedom != null) {
                        Text(freedomHint(freedom), style = Type.footnote, color = if (free < 0) colors.warning else colors.secondaryLabel)
                        Text(
                            "De ${Money.format(freedom.availableCents)} en tus cuentas" +
                                (if (freedom.lines.isEmpty()) ", nada comprometido" else ", ${Money.format(freedom.availableCents - free)} ya tienen destino") +
                                " · toca para ver",
                            style = Type.footnote,
                            color = colors.secondaryLabel,
                        )
                    }
                    if (state.owedToMeCents > 0) {
                        Text("Te deben ${Money.format(state.owedToMeCents)}", style = Type.footnote, color = colors.secondaryLabel)
                    }
                    Spacer(Modifier.height(Spacing.lg))
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
                        MonthStat("Ingresos", state.incomeCents, Icons.Rounded.ArrowDownward, colors.positive, Modifier.weight(1f))
                        MonthStat("Gastos", state.expenseCents, Icons.Rounded.ArrowUpward, colors.negative, Modifier.weight(1f))
                    }
                }
            }
        }

        item(key = "attend-header") {
            SectionHeader(
                "Para atender",
                action = if (state.advice.size > 3) "Ver los ${state.advice.size}" else null,
                onAction = onOpenAdvice,
            )
        }
        item(key = "attend") {
            GroupCard(Modifier.gutter()) {
                if (state.advice.isEmpty()) {
                    ListRow(
                        title = if (state.loading) "Cargando…" else "Todo en orden",
                        subtitle = if (state.loading) null else "Nada urgente que pagar ni que corregir.",
                        leading = { IconBadge(Icons.Rounded.CheckCircle, colors.positive) },
                    )
                } else {
                    AdviceRows(
                        list = state.advice.take(3),
                        // Una línea por consejo: el texto completo está en la pantalla Consejos.
                        detailLines = 1,
                        onOpen = { target -> if (target == AdviceTarget.UPDATE) viewModel.installUpdate() else onOpenAdviceTarget(target) },
                    )
                }
            }
        }

        state.activeTrip?.let { active ->
            item(key = "trip") {
                val elapsed = (LocalDate.now().toEpochDay() - active.trip.startEpochDay + 1).coerceAtLeast(1)
                GroupCard(Modifier.gutter().padding(top = Spacing.md)) {
                    ListRow(
                        title = "Viaje: ${active.trip.name}",
                        subtitle = "${Money.format(active.totalCents)} en ${if (elapsed == 1L) "1 día" else "$elapsed días"}",
                        leading = { IconBadge(Icons.Rounded.Flight, colors.accent) },
                        showChevron = true,
                        onClick = { onOpenTrip(active.trip.id) },
                    )
                }
            }
        }

        item(key = "tiles") {
            val unpaid = state.bills.filter { !it.paid && !it.bill.income }
            val over = state.budgetSpentCents > state.budgetLimitCents
            val debt = state.cards.sumOf { it.second.debtCents }
            val due = state.cards.map { it.second }.filter { it.statementDueCents > 0 }.minByOrNull { it.cycle.dueDate }
            Column(Modifier.gutter().padding(top = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    SummaryTile(
                        label = "Pagos fijos",
                        value = when {
                            state.bills.none { !it.bill.income } -> "Agregar"
                            unpaid.isEmpty() -> "Al día"
                            else -> "${unpaid.size} por pagar"
                        },
                        detail = when {
                            state.bills.none { !it.bill.income } -> "Internet, celular, cuotas"
                            unpaid.isEmpty() -> "Todo pagado este mes"
                            else -> "${unpaid.first().bill.name} · ${billStatusText(unpaid.first())}"
                        },
                        icon = Icons.Rounded.Schedule,
                        color = if (unpaid.any { it.daysLeft <= 3 }) colors.negative else colors.accent,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenBills,
                    )
                    SummaryTile(
                        label = "Deudas",
                        value = when {
                            state.iOweCents > 0 -> "Debes ${Money.format(state.iOweCents)}"
                            state.owedToMeCents > 0 -> "Te deben ${Money.format(state.owedToMeCents)}"
                            else -> "Sin deudas"
                        },
                        detail = when {
                            state.iOweCents > 0 && state.owedToMeCents > 0 -> "Y te deben ${Money.format(state.owedToMeCents)}"
                            state.iOweCents > 0 -> "Ya descontado de lo libre"
                            state.owedToMeCents > 0 -> "Cóbralo o márcalo pagado"
                            else -> "Lo que prestas y te prestan"
                        },
                        icon = Icons.Rounded.Group,
                        color = if (state.iOweCents > 0) colors.warning else colors.accent,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenPeople,
                    )
                }
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    SummaryTile(
                        label = "Tarjeta",
                        value = if (state.cards.isEmpty()) "Sin tarjeta" else Money.format(debt),
                        detail = when {
                            state.cards.isEmpty() -> "Agrégala para controlarla"
                            due != null -> "Paga ${Money.format(due.statementDueCents)} antes del ${Dates.short(due.cycle.dueDate)}"
                            debt > 0 -> "Deuda · cierra el ${Dates.short(state.cards.first().second.cycle.nextClosing)}"
                            else -> "Sin deuda"
                        },
                        icon = Icons.Rounded.CreditCard,
                        color = if (due != null) colors.warning else colors.accent,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenCard,
                    )
                    SummaryTile(
                        label = "Cuentas",
                        value = if (state.accounts.size == 1) "1 cuenta" else "${state.accounts.size} cuentas",
                        detail = state.accounts.maxByOrNull { it.balanceCents }
                            ?.let { "${it.account.name} · ${Money.format(it.balanceCents)}" } ?: "Agrega tu primera cuenta",
                        icon = Icons.Rounded.AccountBalanceWallet,
                        color = colors.accent,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenAccounts,
                    )
                }
                // El presupuesto solo ocupa lugar cuando hay topes definidos; se crean desde Ajustes.
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    val saved = state.goals.sumOf { it.savedCents }
                    val target = state.goals.sumOf { it.targetCents }
                    SummaryTile(
                        label = "Metas",
                        value = if (state.goals.isEmpty()) "Crear meta" else Money.format(saved),
                        detail = when {
                            state.goals.isEmpty() -> "Ahorra para algo concreto"
                            state.goals.size == 1 -> "${state.goals.first().name} · de ${Money.format(target)}"
                            else -> "Guardado en ${state.goals.size} metas"
                        },
                        icon = Icons.Rounded.Flag,
                        color = colors.positive,
                        progress = if (target > 0) saved.toFloat() / target else null,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenGoals,
                    )
                    if (state.budgetLimitCents > 0) {
                        SummaryTile(
                            label = "Presupuesto",
                            value = if (state.budgetLimitCents > 0) "${state.budgetSpentCents * 100 / state.budgetLimitCents} % usado" else "Sin tope",
                            detail = when {
                                state.budgetLimitCents <= 0 -> "Define cuánto gastar"
                                over -> "Te pasaste por ${Money.format(state.budgetSpentCents - state.budgetLimitCents)}"
                                state.budgetWorst != null -> state.budgetWorst.orEmpty()
                                else -> "Quedan ${Money.format(state.budgetLimitCents - state.budgetSpentCents)}"
                            },
                            icon = Icons.Rounded.DonutLarge,
                            color = if (over) colors.negative else if (state.budgetWorst != null) colors.warning else colors.positive,
                            progress = if (state.budgetLimitCents > 0) state.budgetSpentCents.toFloat() / state.budgetLimitCents else null,
                            modifier = Modifier.weight(1f),
                            onClick = onOpenBudgets,
                        )
                    }
                }
            }
        }

        item(key = "recent-header") {
            SectionHeader("Últimos movimientos", action = "Ver todos", onAction = onOpenTransactions)
        }
        item(key = "recent") {
            GroupCard(Modifier.gutter()) {
                if (state.loading) {
                    Text("Cargando…", style = Type.subhead, color = colors.secondaryLabel, modifier = Modifier.padding(Spacing.lg))
                } else if (state.recent.isEmpty()) {
                    EmptyState(
                        icon = Icons.Rounded.ReceiptLong,
                        title = "Sin movimientos todavía",
                        message = "Lo que registres o se detecte automáticamente aparecerá aquí.",
                    )
                } else {
                    state.recent.forEachIndexed { index, row ->
                        TxRowItem(row, divider = index < state.recent.lastIndex) { onEdit(EditorRequest(txId = row.tx.id)) }
                    }
                }
            }
        }
    }

    val freedom = state.freedom
    if (showFreedom && freedom != null) FreedomSheet(freedom) { showFreedom = false }
}

private const val TIGHT_PER_DAY = 500L

/** "Puedes gastar S/ 12.00 por día hasta el 30 dic (tu próximo ingreso)". */
private fun freedomHint(freedom: FreedomSummary): String {
    val until = if (freedom.untilIsIncome) "hasta el ${Dates.short(freedom.until)}, tu próximo ingreso" else "hasta fin de mes"
    val days = if (freedom.days == 1L) "1 día" else "${freedom.days} días"
    return when {
        freedom.freeCents < 0 -> "Te faltan ${Money.format(-freedom.freeCents)} para cubrir lo comprometido $until"
        freedom.freeCents == 0L -> "No queda nada libre $until: todo está comprometido"
        freedom.days == 1L -> "Es lo que puedes gastar hoy ($until)"
        // Con tan poco, "S/ 0.05 por día" no ayuda a nadie.
        freedom.perDayCents < TIGHT_PER_DAY -> "Es todo lo que queda $until ($days): solo lo imprescindible"
        else -> "Puedes gastar ${Money.format(freedom.perDayCents)} por día · $days $until"
    }
}

@Composable
private fun FreedomSheet(freedom: FreedomSummary, onDismiss: () -> Unit) {
    val colors = Ui.colors
    AppSheet(onDismiss = onDismiss, title = "Libre para gastar") { _ ->
        GroupCard {
            ListRow(
                title = "Disponible",
                subtitle = "Efectivo, cuentas y billeteras",
                trailing = { Text(Money.format(freedom.availableCents), style = Type.money, color = colors.label) },
                divider = true,
            )
            freedom.lines.forEach { line ->
                ListRow(
                    title = line.label,
                    titleLines = 2,
                    trailing = { Text("− ${Money.format(line.cents)}", style = Type.money, color = colors.negative) },
                    divider = true,
                )
            }
            ListRow(
                title = "Libre",
                subtitle = freedomHint(freedom),
                subtitleLines = 3,
                trailing = {
                    Text(Money.format(freedom.freeCents), style = Type.money, color = if (freedom.freeCents < 0) colors.negative else colors.positive)
                },
            )
        }
        Text(
            text = "Se resta lo que debes a otras personas, los pagos fijos que faltan y lo que toca pagar de la tarjeta antes de " +
                (if (freedom.untilIsIncome) "tu próximo ingreso." else "fin de mes. Agrega tu sueldo en Pagos fijos para calcularlo hasta el día en que te pagan."),
            style = Type.footnote,
            color = colors.secondaryLabel,
            modifier = Modifier.padding(top = Spacing.md),
        )
    }
}

@Composable
private fun SummaryTile(
    label: String,
    value: String,
    detail: String,
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    onClick: () -> Unit,
) {
    val colors = Ui.colors
    GroupCard(modifier.fillMaxHeight()) {
        Column(
            Modifier
                .fillMaxSize()
                .clickable(role = Role.Button, onClickLabel = "Abrir $label", onClick = onClick)
                .padding(Spacing.lg),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.sm))
                Text(label, style = Type.footnote, color = colors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(value, style = Type.headline, color = colors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (progress != null) {
                Spacer(Modifier.height(Spacing.sm))
                ProgressTrack(fraction = progress, color = color, height = 5.dp)
            }
            Spacer(Modifier.height(Spacing.xs))
            Text(detail, style = Type.footnote, color = colors.secondaryLabel, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MonthStat(label: String, cents: Long, icon: ImageVector, color: Color, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, color, size = 34.dp)
        Spacer(Modifier.width(Spacing.sm))
        Column {
            Text(label, style = Type.footnote, color = Ui.colors.secondaryLabel)
            Text(Money.format(cents), style = Type.moneySmall, color = Ui.colors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun CategoryBar(spend: CategorySpend) {
    val colors = Ui.colors
    val color = spend.category?.let { Color(it.color) } ?: colors.secondaryLabel
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.category(spend.category?.icon), contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.sm))
            Text(
                text = spend.category?.name ?: "Sin categoría",
                style = Type.callout,
                color = colors.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text((spend.fraction * 100).toInt().let { if (it == 0 && spend.cents > 0) "<1%" else "$it%" }, style = Type.moneySmall, color = colors.secondaryLabel)
            Spacer(Modifier.width(Spacing.md))
            Text(Money.format(spend.cents), style = Type.moneySmall, color = colors.label)
        }
        Spacer(Modifier.height(Spacing.sm))
        ProgressTrack(fraction = spend.fraction, color = color, height = 6.dp)
    }
}
