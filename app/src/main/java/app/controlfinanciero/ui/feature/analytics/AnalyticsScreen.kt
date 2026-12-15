package app.controlfinanciero.ui.feature.analytics

import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.controlfinanciero.domain.TxRow
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.ui.designsystem.TxRowItem
import app.controlfinanciero.ui.feature.editor.EditorRequest
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.ui.platform.LocalContext
import app.controlfinanciero.report.MonthPdf
import app.controlfinanciero.domain.Insights
import app.controlfinanciero.domain.MonthClose
import app.controlfinanciero.ui.designsystem.Footnote
import app.controlfinanciero.domain.Recurring
import app.controlfinanciero.domain.RecurringCharge
import java.time.LocalDate
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.CategorySpend
import app.controlfinanciero.domain.CategoryTree
import app.controlfinanciero.domain.Ledger
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.IconBadge
import app.controlfinanciero.ui.designsystem.ListRow
import app.controlfinanciero.ui.designsystem.MonthSwitcher
import app.controlfinanciero.ui.designsystem.ScreenScaffold
import app.controlfinanciero.ui.designsystem.SectionHeader
import app.controlfinanciero.ui.designsystem.Segmented
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.gutter
import app.controlfinanciero.ui.feature.home.CategoryBar
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.YearMonth
import javax.inject.Inject

data class MonthTotals(val month: YearMonth, val incomeCents: Long, val expenseCents: Long)

data class AnalyticsState(
    val loading: Boolean = true,
    val month: YearMonth = YearMonth.now(),
    val showIncome: Boolean = false,
    val totalCents: Long = 0,
    val previousCents: Long = 0,
    /** Día hasta el que se compara con el mes anterior cuando el mes elegido aún no termina. */
    val partialDay: Int? = null,
    val incomeCents: Long = 0,
    val expenseCents: Long = 0,
    val breakdown: List<CategorySpend> = emptyList(),
    val trend: List<MonthTotals> = emptyList(),
    val recurring: List<RecurringCharge> = emptyList(),
    /** Cierre del mes elegido: de aquí salen los gastos hormiga y el PDF. */
    val close: MonthClose? = null,
    /** Detalle de cada categoría del desglose, por id (null: sin categoría). */
    val details: Map<Long?, CategoryDetail> = emptyMap(),
) {
    val canGoForward: Boolean get() = month < YearMonth.now()
}

/** Lo que se ve al tocar una categoría: el mes anterior, sus subcategorías y sus movimientos. */
data class CategoryDetail(val previousCents: Long, val subs: List<Pair<String, Long>>, val rows: List<TxRow>)

@HiltViewModel
class AnalyticsViewModel @Inject constructor(repository: FinanceRepository) : ViewModel() {
    private val month = MutableStateFlow(YearMonth.now())
    private val showIncome = MutableStateFlow(false)

    val state: StateFlow<AnalyticsState> = combine(
        repository.transactions,
        repository.categories,
        repository.accounts,
        month,
        showIncome,
    ) { txs, categories, accounts, month, showIncome ->
        val kind = if (showIncome) TxType.INCOME else TxType.EXPENSE
        val parents = CategoryTree.parents(categories)
        val summary = Ledger.monthSummary(txs, month, kind, parents = parents)
        // El mes en curso se compara con el anterior hasta el mismo día: medio mes contra uno
        // entero siempre parecía "50% menos".
        val today = java.time.LocalDate.now()
        val partialDay = today.dayOfMonth.takeIf { month == YearMonth.from(today) && it < month.lengthOfMonth() }
        val previousMonth = month.minusMonths(1)
        val previousTxs = if (partialDay == null) txs else {
            val cut = Dates.startOfDay(previousMonth.atDay(minOf(partialDay, previousMonth.lengthOfMonth())).plusDays(1))
            txs.filter { it.occurredAt < cut }
        }
        val previous = Ledger.monthSummary(previousTxs, previousMonth, kind, parents = parents)
        // La ventana de seis meses termina en el mes actual o, si se navega atrás, en el elegido.
        val current = YearMonth.now()
        val windowEnd = if (month.plusMonths(5) < current) month.plusMonths(5) else current
        val trend = (5 downTo 0).map { back ->
            val m = windowEnd.minusMonths(back.toLong())
            val s = if (m == month) summary else Ledger.monthSummary(txs, m)
            MonthTotals(m, s.incomeCents, s.expenseCents)
        }
        AnalyticsState(
            loading = false,
            month = month,
            showIncome = showIncome,
            totalCents = if (showIncome) summary.incomeCents else summary.expenseCents,
            previousCents = if (showIncome) previous.incomeCents else previous.expenseCents,
            partialDay = partialDay,
            incomeCents = summary.incomeCents,
            expenseCents = summary.expenseCents,
            breakdown = Ledger.categoryBreakdown(summary, categories),
            trend = trend,
            recurring = Recurring.detect(txs, LocalDate.now()),
            close = MonthClose.build(month, accounts, categories, txs),
            details = run {
                val from = Dates.startOfDay(month.atDay(1))
                val to = Dates.startOfDay(month.plusMonths(1).atDay(1))
                val names = categories.associate { it.id to it.name }
                txs.filter {
                    it.type == kind && it.status == TxStatus.CONFIRMED && it.occurredAt >= from && it.occurredAt < to && !Ledger.isAdjustment(it)
                }.groupBy { tx -> tx.categoryId?.let { parents[it] ?: it } }.mapValues { (root, list) ->
                    CategoryDetail(
                        previousCents = previous.byCategory[root] ?: 0L,
                        // Solo vale desglosar si hay algo anotado en una subcategoría.
                        subs = list.groupBy { it.categoryId }.takeIf { groups -> groups.keys.any { it != root } }.orEmpty()
                            .map { (id, group) -> (if (id == root) "Sin subcategoría" else names[id] ?: "Otra") to group.sumOf { it.amountCents } }
                            .sortedByDescending { it.second },
                        rows = Ledger.rows(list.sortedByDescending { it.amountCents }, categories, accounts),
                    )
                }
            },
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AnalyticsState())

    fun previousMonth() { month.value = month.value.minusMonths(1) }
    fun nextMonth() { if (month.value < YearMonth.now()) month.value = month.value.plusMonths(1) }
    fun selectMonth(value: YearMonth) { if (value <= YearMonth.now()) month.value = value }
    fun setShowIncome(value: Boolean) { showIncome.value = value }
}

@Composable
fun AnalyticsScreen(
    onOpenPlaces: () -> Unit,
    onOpenTrips: () -> Unit,
    onEdit: (EditorRequest) -> Unit = {},
    viewModel: AnalyticsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var opened by remember { mutableStateOf<CategorySpend?>(null) }
    opened?.let { spend ->
        val detail = state.details[spend.category?.id]
        AppSheet(onDismiss = { opened = null }, title = spend.category?.name ?: "Sin categoría") { close ->
            val monthName = Dates.monthLabel(state.month).lowercase(Dates.locale)
            Text("${Money.format(spend.cents)} en $monthName", style = Type.headline, color = colors.label)
            if (detail != null) {
                val versus = Dates.monthLabel(state.month.minusMonths(1)).substringBefore(' ').lowercase(Dates.locale) +
                    (state.partialDay?.let { " hasta el día $it" } ?: "")
                val diff = spend.cents - detail.previousCents
                Text(
                    text = when {
                        detail.previousCents <= 0 -> "En $versus no hubo nada en esta categoría."
                        diff == 0L -> "Igual que en $versus."
                        diff > 0 -> "${Money.format(diff)} más que en $versus (${Money.format(detail.previousCents)})."
                        else -> "${Money.format(-diff)} menos que en $versus (${Money.format(detail.previousCents)})."
                    },
                    style = Type.subhead,
                    color = if (diff > 0 && detail.previousCents > 0 && !state.showIncome) colors.warning else colors.secondaryLabel,
                    modifier = Modifier.padding(top = Spacing.xs, bottom = Spacing.md),
                )
                if (detail.subs.isNotEmpty()) {
                    GroupCard(Modifier.padding(bottom = Spacing.md)) {
                        detail.subs.forEachIndexed { index, (name, cents) ->
                            ListRow(
                                title = name,
                                trailing = { Text(Money.format(cents), style = Type.moneySmall, color = colors.label) },
                                divider = index < detail.subs.lastIndex,
                            )
                        }
                    }
                }
                Text(
                    text = if (detail.rows.size == 1) "1 movimiento, de mayor a menor" else "${detail.rows.size} movimientos, de mayor a menor",
                    style = Type.footnote,
                    color = colors.secondaryLabel,
                    modifier = Modifier.padding(bottom = Spacing.sm),
                )
                GroupCard {
                    detail.rows.forEachIndexed { index, row ->
                        TxRowItem(row, divider = index < detail.rows.lastIndex) {
                            close()
                            onEdit(EditorRequest(txId = row.tx.id))
                        }
                    }
                }
            }
        }
    }
    val context = LocalContext.current

    ScreenScaffold(
        title = "Análisis",
        help = "Cuánto gastaste e ingresaste en el mes y en qué. El mes en curso se compara con el anterior hasta el mismo día, para que la comparación sea justa.\n\n" +
            "Toca una categoría para ver sus subcategorías y movimientos.\n\n" +
            "No cuentan como gasto: los pasos entre tus cuentas, lo que pagaste por otra persona ni los ajustes de saldo.\n\n" +
            "\"Gastos hormiga\" son compras chicas que se repiten y suman más de lo que parece.",
    ) {
        item(key = "month") {
            MonthSwitcher(state.month, state.canGoForward, viewModel::previousMonth, viewModel::nextMonth, Modifier.gutter())
        }
        item(key = "kind") {
            Segmented(
                options = listOf("Gastos", "Ingresos"),
                selected = if (state.showIncome) 1 else 0,
                modifier = Modifier.gutter().padding(top = Spacing.sm),
                onSelect = { viewModel.setShowIncome(it == 1) },
            )
        }

        item(key = "total") {
            GroupCard(Modifier.gutter().padding(top = Spacing.md)) {
                Column(Modifier.padding(Spacing.xl)) {
                    Text(
                        text = if (state.showIncome) "Ingresaste" else "Gastaste",
                        style = Type.subhead,
                        color = colors.secondaryLabel,
                    )
                    Text(Money.format(state.totalCents), style = Type.moneyHero, color = colors.label, maxLines = 1)
                    Text(comparison(state), style = Type.footnote, color = colors.secondaryLabel)
                    if (!state.showIncome && state.incomeCents > 0) {
                        val saved = state.incomeCents - state.expenseCents
                        Text(
                            text = if (saved >= 0) {
                                "Te quedó ${Money.format(saved)} de lo que ingresó (${saved * 100 / state.incomeCents}%)."
                            } else {
                                "Gastaste ${Money.format(-saved)} más de lo que ingresó."
                            },
                            style = Type.footnote,
                            color = if (saved >= 0) colors.secondaryLabel else colors.negative,
                            modifier = Modifier.padding(top = Spacing.xs),
                        )
                    }
                }
            }
        }

        item(key = "breakdown-header") { SectionHeader("Por categoría") }
        item(key = "breakdown") {
            GroupCard(Modifier.gutter()) {
                if (state.breakdown.isEmpty()) {
                    Text(
                        text = if (state.loading) "Cargando…" else "No hay movimientos confirmados en este mes.",
                        style = Type.subhead,
                        color = colors.secondaryLabel,
                        modifier = Modifier.padding(Spacing.lg),
                    )
                } else {
                    Column(Modifier.padding(vertical = Spacing.sm)) {
                        state.breakdown.forEach { spend ->
                            Column(Modifier.fillMaxWidth().clickable { opened = spend }.padding(horizontal = Spacing.lg, vertical = Spacing.sm)) {
                                CategoryBar(spend)
                            }
                        }
                    }
                }
            }
        }

        item(key = "trend-header") { SectionHeader("Últimos 6 meses") }
        item(key = "trend") {
            GroupCard(Modifier.gutter()) {
                TrendChart(state.trend, selected = state.month, onSelect = viewModel::selectMonth)
            }
        }

        if (state.recurring.isNotEmpty()) {
            item(key = "recurring-header") { SectionHeader("Gastos fijos") }
            item(key = "recurring") {
                GroupCard(Modifier.gutter()) {
                    state.recurring.forEachIndexed { index, charge ->
                        ListRow(
                            title = charge.merchant,
                            subtitle = "Próximo cobro cerca del ${Dates.short(charge.nextDate)} · ${charge.times} veces",
                            trailing = { Text(Money.format(charge.cents), style = Type.money, color = colors.label) },
                            divider = index < state.recurring.lastIndex,
                        )
                    }
                }
                Footnote("Suman ${Money.format(state.recurring.sumOf { it.cents })} al mes. Se detectan cuando un mismo cobro se repite cada mes.")
            }
        }

        val leaks = state.close?.leaks
        if (!state.showIncome && leaks != null && leaks.cents > 0) {
            item(key = "leaks-header") { SectionHeader("Gastos hormiga") }
            item(key = "leaks") {
                GroupCard(Modifier.gutter()) {
                    leaks.top.take(5).forEachIndexed { index, leak ->
                        ListRow(
                            title = leak.label,
                            subtitle = "${leak.count} veces · ${Money.format(leak.cents / leak.count)} cada una",
                            trailing = { Text(Money.format(leak.cents), style = Type.money, color = colors.label) },
                            divider = index < minOf(leaks.top.size, 5) - 1,
                        )
                    }
                }
                Footnote("Compras de hasta ${Money.format(Insights.SMALL_CENTS)} que se repiten: ${Money.format(leaks.cents)} este mes. Si cada mes es igual, ${Money.format(leaks.yearCents)} al año.")
            }
        }

        state.close?.takeIf { it.incomeCents > 0 || it.expenseCents > 0 }?.let { close ->
            item(key = "close-header") { SectionHeader("Cierre de mes") }
            item(key = "close") {
                GroupCard(Modifier.gutter()) {
                    ListRow(
                        title = if (close.savedCents >= 0) "Te quedó ${Money.format(close.savedCents)}" else "Gastaste ${Money.format(-close.savedCents)} de más",
                        subtitle = "Entró ${Money.format(close.incomeCents)} · salió ${Money.format(close.expenseCents)}",
                        subtitleLines = 2,
                        divider = true,
                    )
                    ListRow(
                        title = "Compartir el cierre en PDF",
                        subtitle = "Resumen, categorías y gastos más grandes de ${Dates.monthLabel(close.month).lowercase(Dates.locale)}",
                        leading = { IconBadge(Icons.Rounded.PictureAsPdf, colors.accent) },
                        showChevron = true,
                        onClick = { runCatching { MonthPdf.share(context, MonthPdf.write(context, close)) } },
                    )
                }
            }
        }

        item(key = "where-header") { SectionHeader("Lugares") }
        item(key = "where") {
            GroupCard(Modifier.gutter()) {
                ListRow(
                    title = "Dónde gastas",
                    subtitle = "Mapa y ranking por zona",
                    leading = { IconBadge(Icons.Rounded.Place, colors.accent) },
                    showChevron = true,
                    divider = true,
                    onClick = onOpenPlaces,
                )
                ListRow(
                    title = "Viajes",
                    subtitle = "Cuánto gastaste en cada viaje",
                    leading = { IconBadge(Icons.Rounded.Flight, colors.accent) },
                    showChevron = true,
                    onClick = onOpenTrips,
                )
            }
        }
    }
}

private fun comparison(state: AnalyticsState): String {
    val previousName = Dates.monthLabel(state.month.minusMonths(1)).substringBefore(' ').lowercase(Dates.locale)
    val versus = state.partialDay?.let { "$previousName hasta el día $it" } ?: previousName
    if (state.previousCents <= 0) return "Sin datos de $versus para comparar."
    val diff = state.totalCents - state.previousCents
    val percent = (kotlin.math.abs(diff) * 100 / state.previousCents).let { if (it == 0L && diff != 0L) "<1" else it.toString() }
    return when {
        diff == 0L -> "Igual que en $versus."
        diff > 0 -> "$percent% más que en $versus (${Money.format(state.previousCents)})."
        else -> "$percent% menos que en $versus (${Money.format(state.previousCents)})."
    }
}

/**
 * Barras agrupadas de ingresos y gastos por mes, con un solo eje. Tocar un mes lo selecciona:
 * muestra sus valores exactos y cambia el mes analizado en el resto de la pantalla.
 */
@Composable
private fun TrendChart(trend: List<MonthTotals>, selected: YearMonth, onSelect: (YearMonth) -> Unit) {
    val colors = Ui.colors
    val max = trend.maxOfOrNull { maxOf(it.incomeCents, it.expenseCents) }?.coerceAtLeast(1) ?: 1
    val focused = trend.firstOrNull { it.month == selected }

    Column(Modifier.padding(Spacing.lg)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
            LegendItem("Ingresos", colors.seriesIncome, focused?.incomeCents)
            LegendItem("Gastos", colors.seriesExpense, focused?.expenseCents)
        }
        Text(
            text = "Escala hasta ${Money.formatRounded(max)}",
            style = Type.caption,
            color = colors.tertiaryLabel,
            modifier = Modifier.padding(top = Spacing.xs),
        )
        Spacer(Modifier.height(Spacing.md))
        Row(Modifier.fillMaxWidth().height(168.dp), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            trend.forEach { item ->
                val isSelected = item.month == selected
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isSelected) colors.fill else Color.Transparent)
                        .selectable(
                            selected = isSelected,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(item.month) },
                        )
                        .semantics {
                            contentDescription = "${Dates.monthLabel(item.month)}: ingresos ${Money.format(item.incomeCents)}, " +
                                "gastos ${Money.format(item.expenseCents)}"
                        }
                        .padding(horizontal = 2.dp, vertical = Spacing.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Bar(item.incomeCents.toFloat() / max, colors.seriesIncome)
                        Bar(item.expenseCents.toFloat() / max, colors.seriesExpense)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.separator))
                    Text(
                        text = Dates.monthShort(item.month),
                        style = Type.caption,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) colors.label else colors.secondaryLabel,
                        modifier = Modifier.padding(top = Spacing.xs),
                    )
                }
            }
        }
    }
}

@Composable
private fun Bar(fraction: Float, color: Color) {
    val animated by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow),
        label = "bar",
    )
    Box(
        Modifier
            .width(12.dp)
            // Un valor distinto de cero siempre deja una barra visible.
            .fillMaxHeight(if (fraction > 0f) animated.coerceAtLeast(0.015f) else 0f)
            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
            .background(color),
    )
}

@Composable
private fun LegendItem(label: String, color: Color, cents: Long?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, style = Type.footnote, color = Ui.colors.secondaryLabel)
        if (cents != null) {
            Spacer(Modifier.width(6.dp))
            Text(Money.formatRounded(cents), style = Type.moneySmall, color = Ui.colors.label)
        }
    }
}
