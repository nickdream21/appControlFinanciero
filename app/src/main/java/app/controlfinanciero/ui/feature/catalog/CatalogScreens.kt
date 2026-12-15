package app.controlfinanciero.ui.feature.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.ui.feature.editor.EditorRequest
import app.controlfinanciero.domain.CategoryTree
import app.controlfinanciero.domain.Budgets
import app.controlfinanciero.domain.Ledger
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextOverflow
import app.controlfinanciero.ui.designsystem.AppIcons
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.ui.designsystem.AppTextField
import app.controlfinanciero.ui.designsystem.Chip
import app.controlfinanciero.ui.designsystem.Footnote
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.IconBadge
import app.controlfinanciero.ui.designsystem.ListRow
import app.controlfinanciero.ui.designsystem.PrimaryButton
import app.controlfinanciero.ui.designsystem.ProgressTrack
import app.controlfinanciero.ui.designsystem.ScreenScaffold
import app.controlfinanciero.ui.designsystem.SectionHeader
import app.controlfinanciero.ui.designsystem.Segmented
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.SwatchPalette
import app.controlfinanciero.ui.designsystem.TextAction
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.gutter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth
import javax.inject.Inject

/** [children]: subcategorías cuyo gasto también cuenta para el tope. */
data class BudgetLine(val category: CategoryEntity, val limitCents: Long?, val spentCents: Long, val children: List<String> = emptyList())

data class CatalogState(
    val loading: Boolean = true,
    val accounts: List<Pair<AccountEntity, Long>> = emptyList(),
    val archivedAccounts: List<AccountEntity> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val budgets: List<BudgetLine> = emptyList(),
    /** Gastado o recibido este mes en cada categoría (sin sumar subcategorías) y cuántos movimientos tiene en total. */
    val monthByCategory: Map<Long, Long> = emptyMap(),
    val usesByCategory: Map<Long, Int> = emptyMap(),
)

@HiltViewModel
class CatalogViewModel @Inject constructor(private val repository: FinanceRepository) : ViewModel() {
    val state: StateFlow<CatalogState> = combine(
        repository.accounts,
        repository.categories,
        repository.transactions,
        repository.budgets,
    ) { accounts, categories, txs, budgets ->
        val balances = Ledger.balances(accounts, txs, System.currentTimeMillis())
        val spent = Ledger.monthSummary(txs, YearMonth.now(), parents = CategoryTree.parents(categories)).byCategory
        val limits = budgets.associate { it.categoryId to it.limitCents }
        CatalogState(
            loading = false,
            accounts = accounts.filter { !it.archived }.map { it to (balances[it.id] ?: 0L) },
            archivedAccounts = accounts.filter { it.archived },
            categories = categories,
            // El tope va en la categoría principal y cuenta también lo de sus subcategorías.
            budgets = categories.filter { it.kind == CategoryKind.EXPENSE && !it.archived && it.parentId == null }
                .map { root ->
                    BudgetLine(root, limits[root.id], spent[root.id] ?: 0L, categories.filter { it.parentId == root.id && !it.archived }.map { it.name })
                }
                // Primero lo que pide atención: pasados, cerca del tope, con tope y al final sin tope.
                .sortedBy { line ->
                    when {
                        line.limitCents == null -> 3
                        Budgets.level(line.spentCents, line.limitCents) == 100 -> 0
                        Budgets.level(line.spentCents, line.limitCents) == 80 -> 1
                        else -> 2
                    }
                },
            monthByCategory = YearMonth.now().let { month ->
                val own = Ledger.monthSummary(txs, month).byCategory + Ledger.monthSummary(txs, month, TxType.INCOME).byCategory
                own.entries.mapNotNull { (id, cents) -> id?.let { it to cents } }.toMap()
            },
            usesByCategory = txs.mapNotNull { it.categoryId }.groupingBy { it }.eachCount(),
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CatalogState())

    fun saveAccount(account: AccountEntity) = viewModelScope.launch { repository.saveAccount(account) }
    fun adjustBalance(accountId: Long, diffCents: Long) = viewModelScope.launch { repository.adjustBalance(accountId, diffCents) }
    fun removeAccount(account: AccountEntity) = viewModelScope.launch { repository.removeAccount(account) }
    fun restoreAccount(account: AccountEntity) = viewModelScope.launch { repository.saveAccount(account.copy(archived = false)) }
    fun saveCategory(category: CategoryEntity) = viewModelScope.launch { repository.saveCategory(category) }
    fun deleteCategory(id: Long) = viewModelScope.launch { repository.deleteCategory(id) }
    fun moveCategory(id: Long, up: Boolean) = viewModelScope.launch { repository.moveCategory(id, up) }
    fun setBudget(categoryId: Long, limitCents: Long?) = viewModelScope.launch { repository.setBudget(categoryId, limitCents) }
}

// Cuentas

@Composable
fun AccountsScreen(
    onBack: () -> Unit,
    onEdit: (EditorRequest) -> Unit,
    createCard: Boolean = false,
    viewModel: CatalogViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var editing by remember {
        mutableStateOf(if (createCard) AccountEntity(name = "", type = AccountType.CREDIT_CARD, color = SwatchPalette[4]) else null)
    }
    // Cuenta cuyo saldo real no coincide con el de la app, y por cuánto (negativo: falta plata).
    var reconcile by remember { mutableStateOf<Pair<AccountEntity, Long>?>(null) }

    ScreenScaffold(
        title = "Cuentas",
        onBack = onBack,
        help = "Cada cuenta lleva su saldo: lo que pusiste al crearla más todos sus movimientos confirmados.\n\n" +
            "Si el saldo no coincide con el banco, toca la cuenta y escribe el saldo real: la app lo corrige sin inventar un gasto.\n\n" +
            "En una tarjeta de crédito el saldo negativo es lo que debes. Una cuenta de tipo Persona lleva lo que alguien te debe; no cuenta en tu plata disponible.",
        actions = {
            IconButton(onClick = { editing = AccountEntity(name = "", type = AccountType.BANK, sortOrder = state.accounts.size) }) {
                Icon(Icons.Rounded.Add, contentDescription = "Agregar cuenta", tint = colors.accent)
            }
        },
    ) {
        item(key = "accounts") {
            GroupCard(Modifier.gutter()) {
                state.accounts.forEachIndexed { index, (account, balance) ->
                    ListRow(
                        title = account.name,
                        subtitle = when {
                            account.reservedCents > 0 -> "${AppIcons.accountTypeLabel(account.type)} · ${Money.format(account.reservedCents)} apartados"
                            account.type != AccountType.PERSON -> AppIcons.accountTypeLabel(account.type)
                            balance > 0 -> "Te debe"
                            balance < 0 -> "Le debes"
                            else -> "Sin deudas entre ustedes"
                        },
                        leading = { IconBadge(AppIcons.account(account.type), Color(account.color)) },
                        trailing = {
                            Text(
                                text = Money.format(balance),
                                style = Type.money,
                                color = if (balance < 0) colors.negative else colors.label,
                            )
                        },
                        showChevron = true,
                        divider = index < state.accounts.lastIndex,
                        onClick = { editing = account },
                    )
                }
            }
            Footnote("En las tarjetas de crédito el saldo negativo es lo que debes. Una cuenta de tipo Persona lleva lo que alguien te debe (positivo) o lo que le debes (negativo); no cuenta en tu disponible.")
        }
        if (state.archivedAccounts.isNotEmpty()) {
            item(key = "archived-header") { SectionHeader("Archivadas") }
            item(key = "archived") {
                GroupCard(Modifier.gutter()) {
                    state.archivedAccounts.forEachIndexed { index, account ->
                        ListRow(
                            title = account.name,
                            subtitle = "Toca para volver a usarla",
                            leading = { IconBadge(AppIcons.account(account.type), colors.secondaryLabel) },
                            divider = index < state.archivedAccounts.lastIndex,
                            onClick = { viewModel.restoreAccount(account) },
                        )
                    }
                }
            }
        }
    }

    editing?.let { account ->
        AccountSheet(
            initial = account,
            shownBalance = state.accounts.firstOrNull { it.first.id == account.id }?.second ?: account.initialBalanceCents,
            onDismiss = { editing = null },
            onSave = viewModel::saveAccount,
            onReconcile = { saved, diff -> reconcile = saved to diff },
            onRemove = viewModel::removeAccount,
        )
    }
    reconcile?.let { (account, diff) ->
        ReconcileSheet(
            account = account,
            diffCents = diff,
            onDismiss = { reconcile = null },
            onEdit = onEdit,
            onUnknown = { viewModel.adjustBalance(account.id, diff) },
        )
    }
}

/**
 * Cuadre asistido: el saldo real no coincide con el de la app. En vez de ajustarlo en silencio se
 * pregunta qué fue, para que el movimiento que faltaba quede registrado.
 */
@Composable
private fun ReconcileSheet(
    account: AccountEntity,
    diffCents: Long,
    onDismiss: () -> Unit,
    onEdit: (EditorRequest) -> Unit,
    onUnknown: () -> Unit,
) {
    val missing = diffCents < 0
    val amount = kotlin.math.abs(diffCents)
    AppSheet(
        onDismiss = onDismiss,
        title = "${if (missing) "Faltan" else "Sobran"} ${Money.format(amount)} en ${account.name}",
    ) { close ->
        Text(
            text = if (missing) "Tu saldo real es menor que el que llevaba la app. ¿Qué fue?" else "Tu saldo real es mayor que el que llevaba la app. ¿Qué fue?",
            style = Type.subhead,
            color = Ui.colors.secondaryLabel,
            modifier = Modifier.padding(bottom = Spacing.md),
        )
        GroupCard {
            ListRow(
                title = if (missing) "Un gasto que no anoté" else "Un ingreso que no anoté",
                subtitle = "Lo registras ahora con su categoría",
                showChevron = true,
                divider = true,
                onClick = {
                    onEdit(EditorRequest(type = if (missing) TxType.EXPENSE else TxType.INCOME, accountId = account.id, amountCents = amount))
                    close()
                },
            )
            ListRow(
                title = if (missing) "Lo pasé a otra cuenta" else "Vino de otra cuenta mía",
                subtitle = "Una transferencia: no es gasto ni ingreso",
                showChevron = true,
                divider = true,
                onClick = {
                    onEdit(
                        if (missing) EditorRequest(type = TxType.TRANSFER, accountId = account.id, amountCents = amount)
                        else EditorRequest(type = TxType.TRANSFER, toAccountId = account.id, amountCents = amount),
                    )
                    close()
                },
            )
            ListRow(
                title = "No sé",
                subtitle = "Queda anotado como \"Ajuste de saldo\" en tus movimientos",
                showChevron = true,
                onClick = {
                    onUnknown()
                    close()
                },
            )
        }
        Footnote("Si cierras sin elegir, el saldo queda como estaba.")
    }
}

@Composable
private fun AccountSheet(
    initial: AccountEntity,
    /** Saldo que la app muestra hoy para esta cuenta (negativo en tarjetas: la deuda). */
    shownBalance: Long,
    onDismiss: () -> Unit,
    onSave: (AccountEntity) -> Unit,
    /** El saldo real escrito difiere del que muestra la app: se pregunta qué fue. */
    onReconcile: (AccountEntity, Long) -> Unit,
    onRemove: (AccountEntity) -> Unit,
) {
    val isNew = initial.id == 0L
    var name by remember { mutableStateOf(initial.name) }
    var type by remember { mutableStateOf(initial.type) }
    var color by remember { mutableStateOf(initial.color) }
    val isCard = type == AccountType.CREDIT_CARD
    // Se edita el saldo de hoy, no el de partida: lo que el usuario ve en su banco. En tarjetas
    // se guarda en negativo; aquí se muestra como deuda en positivo.
    val shown = if (isNew) initial.initialBalanceCents else shownBalance
    var balance by remember {
        val cents = if (initial.type == AccountType.CREDIT_CARD) -shown else shown
        mutableStateOf(if (cents == 0L) "" else (if (cents < 0) "-" else "") + plainAmount(kotlin.math.abs(cents)))
    }
    var limit by remember { mutableStateOf(initial.creditLimitCents?.let(::plainAmount).orEmpty()) }
    var reserved by remember { mutableStateOf(initial.reservedCents.takeIf { it > 0 }?.let(::plainAmount).orEmpty()) }
    var closingDay by remember { mutableStateOf(initial.closingDay?.toString().orEmpty()) }
    var dueDay by remember { mutableStateOf(initial.dueDay?.toString().orEmpty()) }

    val closing = closingDay.toIntOrNull()?.takeIf { it in 1..31 }
    val due = dueDay.toIntOrNull()?.takeIf { it in 1..31 }
    val negative = balance.trim().startsWith("-")
    val balanceCents = if (balance.isBlank()) 0L else Money.parse(balance.trim().removePrefix("-"))?.let { if (negative) -it else it }
    val valid = name.isNotBlank() && balanceCents != null && (!isCard || (closing != null && due != null))

    val fields = listOf(name, type, color, balance, limit, reserved, closingDay, dueDay)
    val initialFields = remember { fields }
    AppSheet(
        onDismiss = onDismiss,
        title = if (isNew) "Nueva cuenta" else "Editar cuenta",
        dirty = fields != initialFields,
        footer = { close ->
            PrimaryButton("Guardar", enabled = valid) {
                val cents = balanceCents ?: 0L
                val real = if (isCard) -cents else cents
                // En una cuenta de plata propia que ya existe, la diferencia no se esconde en el saldo
                // de partida: se pregunta qué fue. Tarjetas, personas y cuentas nuevas se cuadran directo.
                val ask = !isNew && type.holdsMoney && real != shown
                val saved = initial.copy(
                    name = name.trim(),
                    type = type,
                    color = color,
                    initialBalanceCents = if (ask) initial.initialBalanceCents else Ledger.initialToMatch(initial.initialBalanceCents, shown, real),
                    creditLimitCents = if (isCard) Money.parse(limit) else null,
                    reservedCents = if (type.holdsMoney) Money.parse(reserved)?.coerceAtLeast(0) ?: 0L else 0L,
                    closingDay = if (isCard) closing else null,
                    dueDay = if (isCard) due else null,
                )
                onSave(saved)
                if (ask) onReconcile(saved, real - shown)
                close()
            }
        },
    ) { close ->
        AppTextField(name, { name = it.take(30) }, "Nombre")
        if (isNew) {
            Spacer(Modifier.height(Spacing.md))
            ChoiceRow(AccountType.entries, type, { AppIcons.accountTypeLabel(it) }) { type = it }
        }
        Spacer(Modifier.height(Spacing.md))
        AppTextField(
            value = balance,
            onValueChange = { balance = it },
            label = when {
                isCard -> "Deuda de hoy"
                type == AccountType.PERSON -> "Cuánto te debe hoy (con - si tú le debes)"
                isNew -> "Saldo de hoy"
                else -> "Saldo real de hoy"
            },
            keyboardType = KeyboardType.Decimal,
            prefix = "S/ ",
        )
        if (!isNew) {
            Footnote(
                if (isCard) "Si no coincide con lo que dice tu banco, escribe la deuda real y se cuadra."
                else if (type == AccountType.PERSON) "Para anotar que te pagó o que le pagaste, registra una transferencia entre esta persona y tu cuenta."
                else "Si no coincide con lo que dice tu banco o billetera, escribe el saldo real: te pregunto qué fue la diferencia para dejarla anotada.",
                Modifier.padding(bottom = Spacing.xs),
            )
        }
        if (type.holdsMoney) {
            Spacer(Modifier.height(Spacing.sm))
            AppTextField(reserved, { reserved = it }, "Plata apartada (opcional)", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
            Footnote("Lo que hay en esta cuenta pero no es para gastar: una alcancía, un ahorro o plata de otra persona. Se resta de lo libre.", Modifier.padding(bottom = Spacing.xs))
        }
        if (isCard) {
            Spacer(Modifier.height(Spacing.sm))
            AppTextField(limit, { limit = it }, "Línea de crédito (opcional)", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
            Spacer(Modifier.height(Spacing.sm))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                AppTextField(closingDay, { closingDay = it.filter(Char::isDigit).take(2) }, "Día de cierre", Modifier.weight(1f), KeyboardType.Number)
                AppTextField(dueDay, { dueDay = it.filter(Char::isDigit).take(2) }, "Día de pago", Modifier.weight(1f), KeyboardType.Number)
            }
            Footnote("Ambos días (1 a 31) aparecen en tu estado de cuenta. Con ellos se calcula cuánto pagar y cuándo.", Modifier.padding(bottom = Spacing.xs))
        }
        Spacer(Modifier.height(Spacing.lg))
        SwatchPicker(color) { color = it }
        Spacer(Modifier.height(Spacing.md))
        if (!isNew) {
            TextAction("Eliminar cuenta", color = Ui.colors.negative) {
                onRemove(initial)
                close()
            }
            Footnote("Si la cuenta tiene movimientos se archiva en lugar de borrarse, para no perder el historial.")
        }
    }
}

private fun plainAmount(cents: Long): String = "%d.%02d".format(cents / 100, cents % 100)

// Categorías

@Composable
fun CategoriesScreen(onBack: () -> Unit, viewModel: CatalogViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var editing by remember { mutableStateOf<CategoryEntity?>(null) }

    ScreenScaffold(
        title = "Categorías",
        onBack = onBack,
        help = "Las categorías ordenan tus gastos e ingresos. Una subcategoría (Internet dentro de Servicios) suma también en la principal.\n\n" +
            "Las flechas cambian el orden en que aparecen al registrar un movimiento: sube las que más usas.\n\n" +
            "Al borrar una categoría sus movimientos no se pierden: quedan sin categoría.",
        actions = {
            IconButton(onClick = {
                editing = CategoryEntity(name = "", kind = CategoryKind.EXPENSE, icon = "more", color = SwatchPalette.first(), sortOrder = state.categories.size)
            }) {
                Icon(Icons.Rounded.Add, contentDescription = "Agregar categoría", tint = colors.accent)
            }
        },
    ) {
        listOf(CategoryKind.EXPENSE to "Gastos", CategoryKind.INCOME to "Ingresos").forEach { (kind, label) ->
            // Cada categoría principal seguida de sus subcategorías.
            val ofKind = state.categories.filter { it.kind == kind }
            val ids = ofKind.mapTo(HashSet()) { it.id }
            val list = ofKind.filter { it.parentId == null || it.parentId !in ids }
                .flatMap { root -> listOf(root) + ofKind.filter { it.parentId == root.id } }
            item(key = "header-$kind") { SectionHeader(label) }
            item(key = "list-$kind") {
                GroupCard(Modifier.gutter()) {
                    list.forEachIndexed { index, category ->
                        val parent = category.parentId?.let { id -> ofKind.firstOrNull { it.id == id } }
                        ListRow(
                            title = category.name,
                            modifier = if (parent != null) Modifier.padding(start = Spacing.xl) else Modifier,
                            subtitle = parent?.let { "Dentro de ${it.name}" },
                            leading = { IconBadge(AppIcons.category(category.icon), Color(category.color)) },
                            trailing = {
                                val cents = state.monthByCategory[category.id] ?: 0L
                                Text(
                                    text = if (cents > 0) Money.formatRounded(cents) else "—",
                                    style = Type.moneySmall,
                                    color = if (cents > 0) colors.secondaryLabel else colors.tertiaryLabel,
                                )
                            },
                            showChevron = true,
                            divider = index < list.lastIndex,
                            onClick = { editing = category },
                        )
                    }
                }
            }
        }
    }

    editing?.let { category ->
        CategorySheet(
            category,
            state.categories,
            uses = state.usesByCategory[category.id] ?: 0,
            onDismiss = { editing = null },
            onSave = viewModel::saveCategory,
            onDelete = viewModel::deleteCategory,
            onMove = viewModel::moveCategory,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategorySheet(
    initial: CategoryEntity,
    all: List<CategoryEntity>,
    onDismiss: () -> Unit,
    uses: Int,
    onSave: (CategoryEntity) -> Unit,
    onDelete: (Long) -> Unit,
    onMove: (Long, Boolean) -> Unit,
) {
    val isNew = initial.id == 0L
    val colors = Ui.colors
    var confirmDelete by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(initial.name) }
    var kind by remember { mutableStateOf(initial.kind) }
    var icon by remember { mutableStateOf(initial.icon) }
    var color by remember { mutableStateOf(initial.color) }
    var parentId by remember { mutableStateOf(initial.parentId) }
    // Solo hay dos niveles: una categoría que ya tiene subcategorías no puede meterse dentro de otra.
    val hasChildren = !isNew && all.any { it.parentId == initial.id }
    val possibleParents = all.filter { it.kind == kind && it.parentId == null && it.id != initial.id && !it.archived }

    AppSheet(onDismiss = onDismiss, title = if (isNew) "Nueva categoría" else "Editar categoría") { close ->
        AppTextField(name, { name = it.take(24) }, "Nombre")
        if (isNew) {
            Spacer(Modifier.height(Spacing.md))
            Segmented(listOf("Gasto", "Ingreso"), if (kind == CategoryKind.EXPENSE) 0 else 1) {
                kind = if (it == 0) CategoryKind.EXPENSE else CategoryKind.INCOME
            }
        }
        if (!hasChildren && possibleParents.isNotEmpty()) {
            Text(
                text = "Dentro de (para que sea subcategoría)",
                style = Type.footnote,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(top = Spacing.lg, bottom = Spacing.sm),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Chip("Ninguna", selected = parentId == null) { parentId = null }
                possibleParents.forEach { option -> Chip(option.name, selected = parentId == option.id) { parentId = option.id } }
            }
        }
        Spacer(Modifier.height(Spacing.lg))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            AppIcons.categoryIcons.forEach { (key, vector) ->
                val selected = key == icon
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(if (selected) Color(color) else colors.surface)
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { icon = key }),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(vector, contentDescription = key, tint = if (selected) Color.White else colors.secondaryLabel, modifier = Modifier.size(22.dp))
                }
            }
        }
        Spacer(Modifier.height(Spacing.lg))
        SwatchPicker(color) { color = it }
        Spacer(Modifier.height(Spacing.xl))
        PrimaryButton("Guardar", enabled = name.isNotBlank()) {
            onSave(initial.copy(name = name.trim(), kind = kind, icon = icon, color = color, parentId = parentId.takeIf { !hasChildren }))
            close()
        }
        if (!isNew) {
            Row(Modifier.fillMaxWidth()) {
                TextAction("Subir en la lista", Modifier.weight(1f), color = colors.secondaryLabel) { onMove(initial.id, true) }
                TextAction("Bajar en la lista", Modifier.weight(1f), color = colors.secondaryLabel) { onMove(initial.id, false) }
            }
            TextAction("Eliminar categoría", color = colors.negative) { confirmDelete = true }
            Footnote("El orden de esta lista es el mismo en que aparecen al anotar un movimiento.")
        }
        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("¿Eliminar \"${initial.name}\"?") },
                text = {
                    Text(
                        (if (uses == 0) "No tiene movimientos." else if (uses == 1) "1 movimiento quedará sin categoría." else "$uses movimientos quedarán sin categoría.") +
                            " También se borra su tope y lo aprendido para sus comercios.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDelete = false
                        onDelete(initial.id)
                        close()
                    }) { Text("Eliminar", color = colors.negative) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
            )
        }
    }
}

// Presupuestos

@Composable
fun BudgetsScreen(onBack: () -> Unit, viewModel: CatalogViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var editing by remember { mutableStateOf<BudgetLine?>(null) }

    ScreenScaffold(
        title = "Presupuestos",
        onBack = onBack,
        help = "Un tope es lo máximo que quieres gastar al mes en una categoría. Cuenta también lo de sus subcategorías.\n\n" +
            "La app avisa al llegar al 80 % y al pasarlo. Primero aparecen las categorías que ya se pasaron o están cerca.",
    ) {
        item(key = "intro") {
            Text(
                text = "Pon un tope mensual a las categorías que quieras controlar. Toca una para definirlo.",
                style = Type.subhead,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = Spacing.md),
            )
        }
        item(key = "list") {
            GroupCard(Modifier.gutter()) {
                state.budgets.forEachIndexed { index, line ->
                    Column(Modifier.clickable { editing = line }.padding(Spacing.lg)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(AppIcons.category(line.category.icon), Color(line.category.color), size = 32.dp)
                            Text(
                                text = line.category.name,
                                style = Type.body,
                                color = colors.label,
                                modifier = Modifier.weight(1f).padding(horizontal = Spacing.md),
                            )
                            Text(
                                text = line.limitCents?.let { "${Money.formatRounded(line.spentCents)} de ${Money.formatRounded(it)}" }
                                    ?: "Sin tope",
                                style = Type.moneySmall,
                                color = if (line.limitCents == null) colors.tertiaryLabel else colors.label,
                            )
                        }
                        if (line.children.isNotEmpty()) {
                            Text(
                                text = "Incluye ${line.children.joinToString(", ")}",
                                style = Type.caption,
                                color = colors.secondaryLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 32.dp + Spacing.md, top = 2.dp),
                            )
                        }
                        if (line.limitCents != null) {
                            val over = line.spentCents > line.limitCents
                            val near = !over && Budgets.level(line.spentCents, line.limitCents) == 80
                            Spacer(Modifier.height(Spacing.md))
                            ProgressTrack(
                                fraction = line.spentCents.toFloat() / line.limitCents,
                                color = when {
                                    over -> colors.negative
                                    near -> colors.warning
                                    else -> Color(line.category.color)
                                },
                                height = 6.dp,
                            )
                            if (over || near) {
                                Text(
                                    text = if (over) "Te pasaste por ${Money.format(line.spentCents - line.limitCents)}" else "Cerca del tope",
                                    style = Type.caption,
                                    color = if (over) colors.negative else colors.warning,
                                    modifier = Modifier.padding(top = Spacing.xs),
                                )
                            }
                        }
                    }
                    if (index < state.budgets.lastIndex) {
                        Box(Modifier.fillMaxWidth().padding(start = Spacing.lg).height(0.5.dp).background(colors.separator))
                    }
                }
            }
        }
    }

    editing?.let { line ->
        var amount by remember(line.category.id) { mutableStateOf(line.limitCents?.let(::plainAmount).orEmpty()) }
        val cents = Money.parse(amount)
        AppSheet(onDismiss = { editing = null }, title = "Tope de ${line.category.name}") { close ->
            AppTextField(amount, { amount = it }, "Tope mensual", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
            Footnote("Este mes llevas ${Money.format(line.spentCents)} en esta categoría.")
            Spacer(Modifier.height(Spacing.xl))
            PrimaryButton("Guardar", enabled = cents != null && cents > 0) {
                viewModel.setBudget(line.category.id, cents)
                close()
            }
            if (line.limitCents != null) {
                TextAction("Quitar tope", color = colors.negative) {
                    viewModel.setBudget(line.category.id, null)
                    close()
                }
            }
        }
    }
}

// Piezas compartidas

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChoiceRow(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        options.forEach { option -> Chip(label(option), selected = option == selected) { onSelect(option) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SwatchPicker(selected: Long, onSelect: (Long) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        SwatchPalette.forEachIndexed { index, value ->
            val isSelected = value == selected
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .then(if (isSelected) Modifier.border(3.dp, Ui.colors.label, CircleShape) else Modifier)
                    .padding(if (isSelected) 6.dp else 0.dp)
                    .clip(CircleShape)
                    .background(Color(value))
                    .semantics { contentDescription = "Color ${index + 1}" }
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(value) }),
            )
        }
    }
}
