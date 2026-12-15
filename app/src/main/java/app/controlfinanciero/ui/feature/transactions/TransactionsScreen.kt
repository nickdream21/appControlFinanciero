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
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.RawNotificationEntity
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.ui.designsystem.ListRow
import java.time.LocalDate
import javax.inject.Inject

data class DayGroup(val date: LocalDate, val netCents: Long, val rows: List<TxRow>)

data class TransactionsState(
    val loading: Boolean = true,
    val query: String = "",
    val filter: Int = 0,
    val groups: List<DayGroup> = emptyList(),
    val hasAny: Boolean = false,
    /** Cuotas y otros movimientos con fecha futura: van aparte para no tapar lo de hoy. */
    val upcoming: List<DayGroup> = emptyList(),
    val upcomingCount: Int = 0,
    val upcomingCents: Long = 0,
    val accounts: List<AccountEntity> = emptyList(),
    val accountId: Long? = null,
    /** Suma de lo que se ve cuando hay búsqueda o filtro; null si se muestra todo. */
    val resultCents: Long? = null,
    val resultCount: Int = 0,
)

@HiltViewModel
class TransactionsViewModel @Inject constructor(repository: FinanceRepository) : ViewModel() {
    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(0)
    private val accountId = MutableStateFlow<Long?>(null)

    private val allRows = combine(repository.transactions, repository.categories, repository.accounts) { txs, categories, accounts ->
        Ledger.rows(txs.filter { it.status == TxStatus.CONFIRMED }, categories, accounts)
    }

    val state: StateFlow<TransactionsState> = combine(allRows, query, filter, accountId, repository.accounts) { rows, query, filter, accountId, accounts ->
        val needle = query.normalizedKey()
        val type = FILTER_TYPES[filter]
        val visible = rows.filter { row ->
            (type == null || row.tx.type == type) && (needle.isEmpty() || row.matches(needle)) &&
                (accountId == null || row.tx.accountId == accountId || row.tx.toAccountId == accountId)
        }
        fun net(list: List<TxRow>) = list.sumOf {
            // Una corrección de saldo no es plata que entró ni salió ese día.
            if (Ledger.isAdjustment(it.tx)) return@sumOf 0L
            when (it.tx.type) {
                TxType.INCOME -> it.tx.amountCents
                TxType.EXPENSE -> -it.tx.amountCents
                TxType.TRANSFER -> 0L
            }
        }
        fun byDay(list: List<TxRow>) = list.groupBy { Dates.toDate(it.tx.occurredAt) }.map { (date, dayRows) -> DayGroup(date, net(dayRows), dayRows) }
        val now = System.currentTimeMillis()
        val (future, past) = visible.partition { it.tx.occurredAt > now }
        val filtering = needle.isNotEmpty() || type != null || accountId != null
        TransactionsState(
            loading = false,
            query = query,
            filter = filter,
            groups = byDay(past),
            hasAny = rows.isNotEmpty(),
            upcoming = byDay(future.sortedBy { it.tx.occurredAt }),
            upcomingCount = future.size,
            // También las cuotas compradas para otra persona: el banco las carga igual.
            upcomingCents = future.filter { it.tx.type == TxType.EXPENSE || it.tx.installmentPlanId != null }.sumOf { it.tx.amountCents },
            accounts = accounts.filter { !it.archived },
            accountId = accountId,
            // De transferencias se suma el monto movido; de lo demás, lo que entra menos lo que sale.
            resultCents = if (!filtering) null else if (type == TxType.TRANSFER) past.sumOf { it.tx.amountCents } else net(past),
            resultCount = past.size,
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionsState())

    fun setQuery(value: String) { query.value = value }
    fun setFilter(index: Int) { filter.value = index }
    fun setAccount(id: Long?) { accountId.value = id }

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
    var showUpcoming by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = "Movimientos",
        help = "Todo lo confirmado, del más reciente al más antiguo. Toca uno para corregirlo o borrarlo.\n\n" +
            "El buscador encuentra por comercio, categoría, cuenta, medio de pago o monto. Con un filtro puesto verás cuántos son y cuánto suman.\n\n" +
            "Las cuotas con fecha futura van aparte: aún no cuentan en tus saldos.\n\n" +
            "Un \"Ajuste de saldo\" es una corrección para cuadrar con el banco: no cuenta como gasto ni ingreso.",
    ) {
        item(key = "search") {
            AppTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                label = "Buscar por comercio, categoría, cuenta, Yape o monto",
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

        if (state.accounts.size > 1) {
            item(key = "accounts") {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.lg).padding(top = Spacing.md),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Chip("Todas las cuentas", selected = state.accountId == null) { viewModel.setAccount(null) }
                    state.accounts.forEach { account ->
                        Chip(account.name, selected = state.accountId == account.id) {
                            viewModel.setAccount(account.id.takeIf { it != state.accountId })
                        }
                    }
                }
            }
        }
        state.resultCents?.let { cents ->
            if (state.resultCount > 0) {
                item(key = "result") {
                    Text(
                        text = "${state.resultCount} ${if (state.resultCount == 1) "movimiento" else "movimientos"} · ${Money.format(cents, showPlus = state.filter != 3)}",
                        style = Type.footnote,
                        color = colors.secondaryLabel,
                        modifier = Modifier.padding(horizontal = 20.dp).padding(top = Spacing.md),
                    )
                }
            }
        }
        if (state.upcomingCount > 0) {
            item(key = "upcoming") {
                GroupCard(Modifier.gutter().padding(top = Spacing.lg)) {
                    ListRow(
                        title = if (state.upcomingCount == 1) "1 movimiento con fecha futura" else "${state.upcomingCount} movimientos con fecha futura",
                        subtitle = if (showUpcoming) "Toca para ocultarlos" else "Cuotas por cargar: ${Money.format(state.upcomingCents)}. Aún no cuentan en tus saldos.",
                        subtitleLines = 2,
                        showChevron = !showUpcoming,
                        onClick = { showUpcoming = !showUpcoming },
                    )
                }
            }
            if (showUpcoming) {
                items(state.upcoming, key = { "f${it.date.toEpochDay()}" }) { group ->
                    Text(
                        text = Dates.dayLabel(group.date),
                        style = Type.subhead,
                        color = colors.secondaryLabel,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = Spacing.lg, bottom = Spacing.sm),
                    )
                    GroupCard(Modifier.gutter()) {
                        group.rows.forEachIndexed { index, row ->
                            TxRowItem(row, divider = index < group.rows.lastIndex) { onEdit(EditorRequest(txId = row.tx.id)) }
                        }
                    }
                }
            }
        }

        if (state.groups.isEmpty() && state.upcomingCount == 0 && !state.loading) {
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

    /** Lo último confirmado o descartado, para poder deshacerlo. */
    data class Undo(val tx: app.controlfinanciero.data.db.TransactionEntity, val discarded: Boolean)

    private val _undo = MutableStateFlow<Undo?>(null)
    val undo: StateFlow<Undo?> = _undo

    fun confirm(row: TxRow) = viewModelScope.launch {
        repository.saveTransaction(row.tx.copy(status = TxStatus.CONFIRMED))
        _undo.value = Undo(row.tx, discarded = false)
    }

    fun discard(row: TxRow) = viewModelScope.launch {
        repository.discardCaptured(row.tx)
        _undo.value = Undo(row.tx, discarded = true)
    }

    fun undoLast() {
        val last = _undo.value ?: return
        _undo.value = null
        viewModelScope.launch { repository.restorePending(last.tx, last.discarded) }
    }

    fun confirmAll() = viewModelScope.launch { repository.confirmAllPending() }

    /** Confirma solo los que ya se sabe qué son: transferencias y los que tienen categoría. */
    fun confirmReady() = viewModelScope.launch {
        rows.value.orEmpty().filter { it.ready }.forEach { repository.saveTransaction(it.tx.copy(status = TxStatus.CONFIRMED)) }
    }

    /** Cuentas propias con plata, para marcar un aviso como paso de una a otra. */
    val ownAccounts: StateFlow<List<AccountEntity>> = repository.accounts
        .map { list -> list.filter { !it.archived && it.type.holdsMoney } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun markOwnTransfer(row: TxRow, otherAccountId: Long) = viewModelScope.launch { repository.markOwnTransfer(row.tx, otherAccountId) }

    /** Personas y grupos con quienes hay cuentas pendientes, para marcar un ingreso como pago suyo. */
    val people: StateFlow<List<AccountEntity>> = repository.accounts
        .map { list -> list.filter { !it.archived && it.type == app.controlfinanciero.data.db.AccountType.PERSON } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun markDebtPayment(row: TxRow, person: AccountEntity) = viewModelScope.launch { repository.markDebtPayment(row.tx, person) }

    private val _raw = MutableStateFlow<RawNotificationEntity?>(null)
    val raw: StateFlow<RawNotificationEntity?> = _raw

    fun showRaw(row: TxRow) = viewModelScope.launch { _raw.value = repository.rawOf(row.tx) }
    fun hideRaw() { _raw.value = null }
}

@Composable
fun InboxScreen(onBack: () -> Unit, onEdit: (EditorRequest) -> Unit, viewModel: InboxViewModel = hiltViewModel()) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    val ownAccounts by viewModel.ownAccounts.collectAsStateWithLifecycle()
    val raw by viewModel.raw.collectAsStateWithLifecycle()
    val undo by viewModel.undo.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var transferFor by remember { mutableStateOf<TxRow?>(null) }
    var debtFor by remember { mutableStateOf<TxRow?>(null) }
    val people by viewModel.people.collectAsStateWithLifecycle()

    ScreenScaffold(
        title = "Por revisar",
        onBack = onBack,
        help = "Aquí llega lo que la app leyó de tus avisos de Yape, Plin y bancos. Mientras no lo confirmes no cuenta en tus saldos.\n\n" +
            "Elige la categoría y confirma. Lo que corrijas se recuerda para la próxima vez.\n\n" +
            "\"Es entre mis cuentas\": plata que pasaste de una cuenta tuya a otra; no es ingreso ni gasto.\n\n" +
            "\"Es el pago de alguien que me debe\": baja su deuda y recuerda su nombre.\n\n" +
            "\"Ver el aviso\" muestra el texto original, con fecha y hora.",
    ) {
        val list = rows ?: return@ScreenScaffold
        undo?.let { last ->
            item(key = "undo") {
                GroupCard(Modifier.gutter().padding(bottom = Spacing.md)) {
                    ListRow(
                        title = (if (last.discarded) "Descartaste " else "Confirmaste ") + Money.format(last.tx.amountCents) +
                            (last.tx.merchant?.let { " · $it" }.orEmpty()),
                        subtitle = "Toca para deshacerlo",
                        onClick = viewModel::undoLast,
                    )
                }
            }
        }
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
                text = "Elige la categoría y confirma. Toca el movimiento para cambiar la cuenta u otro dato.",
                style = Type.subhead,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = Spacing.md),
            )
        }
        items(list, key = { it.tx.id }) { row ->
            GroupCard(Modifier.gutter().padding(bottom = Spacing.md)) {
                Text(
                    text = Dates.shortWithTime(row.tx.occurredAt),
                    style = Type.footnote,
                    color = colors.secondaryLabel,
                    modifier = Modifier.padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.md),
                )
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
                val canBeOwn = row.tx.type != TxType.TRANSFER && ownAccounts.any { it.id != row.tx.accountId }
                if (canBeOwn || row.tx.rawNotificationId != null) {
                    Row(Modifier.fillMaxWidth()) {
                        if (canBeOwn) TextAction("Es entre mis cuentas", Modifier.weight(1f), color = colors.secondaryLabel) { transferFor = row }
                        if (row.tx.rawNotificationId != null) {
                            TextAction("Ver el aviso", Modifier.weight(1f), color = colors.secondaryLabel) { viewModel.showRaw(row) }
                        }
                    }
                }
                if (row.tx.type == TxType.INCOME && people.isNotEmpty()) {
                    TextAction("Es el pago de alguien que me debe", color = colors.secondaryLabel) { debtFor = row }
                }
                Row(Modifier.fillMaxWidth()) {
                    TextAction("Descartar", Modifier.weight(1f), color = colors.negative) { viewModel.discard(row) }
                    TextAction("Confirmar", Modifier.weight(1f)) { viewModel.confirm(row) }
                }
            }
        }
        if (list.size > 1) {
            val ready = list.count { it.ready }
            item(key = "confirm-all") {
                Column {
                    if (ready in 1 until list.size) {
                        PrimaryButton(
                            if (ready == 1) "Confirmar el que ya está listo" else "Confirmar los $ready que ya están listos",
                            Modifier.gutter().padding(top = Spacing.sm),
                        ) { viewModel.confirmReady() }
                        TextAction("Confirmar los ${list.size}, también sin categoría") { viewModel.confirmAll() }
                    } else {
                        PrimaryButton("Confirmar los ${list.size}", Modifier.gutter().padding(top = Spacing.sm)) { viewModel.confirmAll() }
                    }
                }
            }
        }
    }

    transferFor?.let { row ->
        val incoming = row.tx.type == TxType.INCOME
        AppSheet(onDismiss = { transferFor = null }, title = if (incoming) "¿De qué cuenta tuya vino?" else "¿A qué cuenta tuya fue?") { close ->
            Text(
                text = "${Money.format(row.tx.amountCents)} ${if (incoming) "entraron a" else "salieron de"} ${row.account?.name ?: "tu cuenta"}. " +
                    "Quedará como plata pasada entre tus cuentas: no es ingreso ni gasto.",
                style = Type.subhead,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(bottom = Spacing.md),
            )
            val options = ownAccounts.filter { it.id != row.tx.accountId }
            GroupCard {
                options.forEachIndexed { index, account ->
                    ListRow(title = account.name, divider = index < options.lastIndex, showChevron = true, onClick = {
                        viewModel.markOwnTransfer(row, account.id)
                        close()
                    })
                }
            }
        }
    }

    debtFor?.let { row ->
        AppSheet(onDismiss = { debtFor = null }, title = "¿Quién te pagó?") { close ->
            Text(
                text = "${Money.format(row.tx.amountCents)}${row.tx.merchant?.let { " de $it" }.orEmpty()} bajan lo que te debe. " +
                    "Su nombre se recuerda: el próximo pago suyo se anotará solo.",
                style = Type.subhead,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(bottom = Spacing.md),
            )
            GroupCard {
                people.forEachIndexed { index, person ->
                    ListRow(title = person.name, divider = index < people.lastIndex, showChevron = true, onClick = {
                        viewModel.markDebtPayment(row, person)
                        close()
                    })
                }
            }
        }
    }

    raw?.let { notice ->
        AppSheet(onDismiss = viewModel::hideRaw, title = "Aviso original") { _ ->
            Text(Dates.shortWithTime(notice.postedAt), style = Type.footnote, color = colors.secondaryLabel)
            notice.title?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = Type.headline, color = colors.label, modifier = Modifier.padding(top = Spacing.sm))
            }
            Text(notice.text, style = Type.body, color = colors.label, modifier = Modifier.padding(top = Spacing.sm, bottom = Spacing.lg))
        }
    }
}

/** Ya se sabe qué es: una transferencia, o un gasto o ingreso con categoría. */
private val TxRow.ready: Boolean get() = tx.type == TxType.TRANSFER || tx.categoryId != null
