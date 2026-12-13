package app.controlfinanciero.ui.feature.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.ui.designsystem.CategoryPicker
import app.controlfinanciero.ui.designsystem.Chip
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.core.normalizedKey
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.Ledger
import app.controlfinanciero.domain.TxRow
import app.controlfinanciero.ui.designsystem.AppTextField
import app.controlfinanciero.ui.designsystem.EmptyState
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.PrimaryButton
import app.controlfinanciero.ui.designsystem.ScreenScaffold
import app.controlfinanciero.ui.designsystem.Segmented
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.TextAction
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class DayGroup(val date: LocalDate, val netCents: Long, val rows: List<TxRow>)

data class TransactionsState(
    val loading: Boolean = true,
    val query: String = "",
    val filter: Int = 0,
    val groups: List<DayGroup> = emptyList(),
    val hasAny: Boolean = false,
)

@HiltViewModel
class TransactionsViewModel @Inject constructor(repository: FinanceRepository) : ViewModel() {
    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(0)

    private val allRows = combine(repository.transactions, repository.categories, repository.accounts) { txs, categories, accounts ->
        Ledger.rows(txs.filter { it.status == TxStatus.CONFIRMED }, categories, accounts)
    }

    val state: StateFlow<TransactionsState> = combine(allRows, query, filter) { rows, query, filter ->
        val needle = query.normalizedKey()
        val type = FILTER_TYPES[filter]
        val visible = rows.filter { row ->
            (type == null || row.tx.type == type) && (needle.isEmpty() || row.matches(needle))
        }
        val groups = visible.groupBy { Dates.toDate(it.tx.occurredAt) }.map { (date, dayRows) ->
            val net = dayRows.sumOf {
                when (it.tx.type) {
                    TxType.INCOME -> it.tx.amountCents
                    TxType.EXPENSE -> -it.tx.amountCents
                    TxType.TRANSFER -> 0L
                }
            }
            DayGroup(date, net, dayRows)
        }
        TransactionsState(loading = false, query = query, filter = filter, groups = groups, hasAny = rows.isNotEmpty())
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionsState())

    fun setQuery(value: String) { query.value = value }
    fun setFilter(index: Int) { filter.value = index }

    private fun TxRow.matches(needle: String): Boolean =
        listOfNotNull(tx.merchant, tx.note, tx.channel, category?.name, account?.name, toAccount?.name, Money.format(tx.amountCents))
            .any { it.normalizedKey().contains(needle) }

    private companion object {
        val FILTER_TYPES = listOf(null, TxType.EXPENSE, TxType.INCOME, TxType.TRANSFER)
    }
}

@Composable
fun TransactionsScreen(onEdit: (EditorRequest) -> Unit, viewModel: TransactionsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors

    ScreenScaffold(title = "Movimientos") {
        item(key = "search") {
            AppTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                label = "Buscar por comercio, categoría, Yape, Plin o monto",
                modifier = Modifier.gutter(),
            )
        }
        item(key = "filter") {
            Segmented(
                options = listOf("Todos", "Gastos", "Ingresos", "Transf."),
                selected = state.filter,
                modifier = Modifier.gutter().padding(top = Spacing.md),
                onSelect = viewModel::setFilter,
            )
        }

        if (state.groups.isEmpty() && !state.loading) {
            item(key = "empty") {
                if (state.hasAny) {
                    EmptyState(Icons.Rounded.SearchOff, "Sin resultados", "Ningún movimiento coincide con la búsqueda o el filtro.")
                } else {
                    EmptyState(
                        icon = Icons.Rounded.ReceiptLong,
                        title = "Sin movimientos todavía",
                        message = "Registra tu primer gasto o ingreso para empezar a ver en qué se va tu plata.",
                        actionLabel = "Agregar movimiento",
                        onAction = { onEdit(EditorRequest()) },
                    )
                }
            }
        }

        items(state.groups, key = { it.date.toEpochDay() }) { group ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = Spacing.xl, bottom = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(Dates.dayLabel(group.date), style = Type.headline, color = colors.label, modifier = Modifier.weight(1f))
                if (group.netCents != 0L) {
                    Text(Money.format(group.netCents, showPlus = true), style = Type.moneySmall, color = colors.secondaryLabel)
                }
            }
            GroupCard(Modifier.gutter()) {
                group.rows.forEachIndexed { index, row ->
                    TxRowItem(row, divider = index < group.rows.lastIndex) { onEdit(EditorRequest(txId = row.tx.id)) }
                }
            }
        }
    }
}

// Bandeja de movimientos detectados automáticamente

@HiltViewModel
class InboxViewModel @Inject constructor(private val repository: FinanceRepository) : ViewModel() {
    val categories: StateFlow<List<CategoryEntity>> = repository.categories
        .map { list -> list.filter { !it.archived } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Pone la categoría sin confirmar todavía; queda aprendida para ese comercio. */
    fun categorize(row: TxRow, categoryId: Long) = viewModelScope.launch {
        repository.saveTransaction(row.tx.copy(categoryId = categoryId))
    }

    val rows: StateFlow<List<TxRow>?> = combine(repository.transactions, repository.categories, repository.accounts) { txs, categories, accounts ->
        Ledger.rows(txs.filter { it.status == TxStatus.PENDING }, categories, accounts)
    }.map<List<TxRow>, List<TxRow>?> { it }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun confirm(row: TxRow) = viewModelScope.launch {
        repository.saveTransaction(row.tx.copy(status = TxStatus.CONFIRMED))
    }

    fun discard(row: TxRow) = viewModelScope.launch { repository.discardCaptured(row.tx) }

    fun confirmAll() = viewModelScope.launch { repository.confirmAllPending() }
}

@Composable
fun InboxScreen(onBack: () -> Unit, onEdit: (EditorRequest) -> Unit, viewModel: InboxViewModel = hiltViewModel()) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val colors = Ui.colors

    ScreenScaffold(title = "Por revisar", onBack = onBack) {
        val list = rows ?: return@ScreenScaffold
        if (list.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.CheckCircle,
                    title = "Todo al día",
                    message = "Cuando se detecte un pago o ingreso aparecerá aquí para que lo confirmes.",
                )
            }
            return@ScreenScaffold
        }
        item(key = "intro") {
            Text(
                text = "Elige la categoría y confirma. Toca el movimiento para cambiar la cuenta u otro dato. Lo que corrijas se recuerda para la próxima vez.",
                style = Type.subhead,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = Spacing.md),
            )
        }
        items(list, key = { it.tx.id }) { row ->
            GroupCard(Modifier.gutter().padding(bottom = Spacing.md)) {
                TxRowItem(row, divider = true) { onEdit(EditorRequest(txId = row.tx.id)) }
                val kind = if (row.tx.type == TxType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
                val options = categories.filter { it.kind == kind && (!it.archived || it.id == row.tx.categoryId) }
                if (row.tx.type != TxType.TRANSFER && options.isNotEmpty()) {
                    CategoryPicker(
                        categories = options,
                        selectedId = row.tx.categoryId,
                        onSelect = { id -> id?.let { viewModel.categorize(row, it) } },
                        modifier = Modifier.padding(vertical = Spacing.sm),
                        wrap = false,
                        icons = false,
                    )
                }
                Row(Modifier.fillMaxWidth()) {
                    TextAction("Descartar", Modifier.weight(1f), color = colors.negative) { viewModel.discard(row) }
                    TextAction("Confirmar", Modifier.weight(1f)) { viewModel.confirm(row) }
                }
            }
        }
        if (list.size > 1) {
            item(key = "confirm-all") {
                PrimaryButton("Confirmar los ${list.size}", Modifier.gutter().padding(top = Spacing.sm)) { viewModel.confirmAll() }
            }
        }
    }
}
