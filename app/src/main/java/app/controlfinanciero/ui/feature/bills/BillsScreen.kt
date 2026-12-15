package app.controlfinanciero.ui.feature.bills

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.domain.BillStatus
import app.controlfinanciero.domain.Bills
import app.controlfinanciero.domain.CategoryTree
import app.controlfinanciero.domain.Upcoming
import app.controlfinanciero.domain.UpcomingPayment
import app.controlfinanciero.core.Dates
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.ui.designsystem.AppTextField
import app.controlfinanciero.ui.designsystem.CategoryPicker
import app.controlfinanciero.ui.designsystem.Chip
import app.controlfinanciero.ui.designsystem.EmptyState
import app.controlfinanciero.ui.designsystem.Footnote
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.IconBadge
import app.controlfinanciero.ui.designsystem.ListRow
import app.controlfinanciero.ui.designsystem.PrimaryButton
import app.controlfinanciero.ui.designsystem.ScreenScaffold
import app.controlfinanciero.ui.designsystem.SectionHeader
import app.controlfinanciero.ui.designsystem.Segmented
import app.controlfinanciero.ui.feature.editor.EditorRequest
import app.controlfinanciero.ui.designsystem.Spacing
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
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

data class BillsState(
    val loading: Boolean = true,
    val bills: List<BillStatus> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val incomeCategories: List<CategoryEntity> = emptyList(),
    /** Cuentas donde puede entrar un ingreso fijo. */
    val accounts: List<AccountEntity> = emptyList(),
    /** Cuentas con que se puede pagar: también la tarjeta de crédito. */
    val payAccounts: List<AccountEntity> = emptyList(),
    /** Pagos fijos, tarjeta y deudas con personas de los próximos 30 días, por fecha. */
    val upcoming: List<UpcomingPayment> = emptyList(),
)

@HiltViewModel
class BillsViewModel @Inject constructor(private val repository: FinanceRepository) : ViewModel() {
    val state: StateFlow<BillsState> = combine(
        repository.bills,
        repository.transactions,
        repository.categories,
        repository.accounts,
    ) { bills, txs, categories, accounts ->
        BillsState(
            loading = false,
            bills = Bills.statuses(bills, txs, CategoryTree.parents(categories), LocalDate.now()),
            categories = categories.filter { it.kind == CategoryKind.EXPENSE && !it.archived },
            incomeCategories = categories.filter { it.kind == CategoryKind.INCOME && !it.archived },
            accounts = accounts.filter { !it.archived && it.type.holdsMoney },
            payAccounts = accounts.filter { !it.archived && it.type != AccountType.PERSON },
            upcoming = Upcoming.within(accounts, txs, bills, CategoryTree.parents(categories), LocalDate.now(), System.currentTimeMillis()),
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BillsState())

    fun save(bill: BillEntity) = viewModelScope.launch { repository.saveBill(bill) }
    fun delete(id: Long) = viewModelScope.launch { repository.deleteBill(id) }
}

/** Texto corto del estado: "Pagado", "Vence el 12 · en 3 días", "Venció el 5 · sin pagar". */
fun billStatusText(status: BillStatus): String {
    val day = status.due.dayOfMonth
    if (status.bill.income) {
        return when {
            status.paid -> "Ya llegó este mes"
            status.daysLeft < 0 -> "Se esperaba el $day · sin registrar"
            status.daysLeft == 0L -> "Llega hoy"
            status.daysLeft == 1L -> "Llega mañana"
            else -> "Llega el $day · en ${status.daysLeft} días"
        }
    }
    return when {
        status.paid -> "Pagado este mes"
        status.daysLeft < 0 -> "Venció el $day · sin pagar"
        status.daysLeft == 0L -> "Vence hoy"
        status.daysLeft == 1L -> "Vence mañana"
        else -> "Vence el $day · en ${status.daysLeft} días"
    }
}

/** " · tu parte de S/ 85.00 entre 3" cuando el pago se reparte; vacío si no. */
fun billShareText(bill: BillEntity): String {
    val total = bill.amountCents ?: return ""
    return if (bill.sharedAmong > 1) " · tu parte de ${Money.format(total)} entre ${bill.sharedAmong}" else ""
}

@Composable
fun BillBadge(status: BillStatus) {
    val colors = Ui.colors
    when {
        status.paid -> IconBadge(Icons.Rounded.CheckCircle, colors.positive)
        status.bill.income -> IconBadge(Icons.Rounded.ArrowDownward, if (status.daysLeft <= 0) colors.warning else colors.positive)
        status.daysLeft < 0 -> IconBadge(Icons.Rounded.Schedule, colors.negative)
        status.daysLeft <= 3 -> IconBadge(Icons.Rounded.Schedule, colors.warning)
        else -> IconBadge(Icons.Rounded.Schedule, colors.secondaryLabel)
    }
}

@Composable
fun BillsScreen(onBack: () -> Unit, onEdit: (EditorRequest) -> Unit, viewModel: BillsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var editing by remember { mutableStateOf<BillEntity?>(null) }

    ScreenScaffold(
        title = "Pagos fijos",
        onBack = onBack,
        help = "Los pagos que se repiten cada mes (luz, internet, alquiler) y la plata que te llega fija, como el sueldo.\n\n" +
            "Un pago se marca solo cuando registras un gasto con ese nombre, esa subcategoría o ese monto. También puedes marcarlo con \"Ya lo pagué\" desde el recordatorio.\n\n" +
            "Lo que falta pagar antes de tu próximo ingreso se descuenta de \"Libre para gastar\".\n\n" +
            "Si pones la cuenta con que lo pagas, el registro del pago se abre ya con esa cuenta.",
        actions = {
            IconButton(onClick = { editing = BillEntity(name = "", dueDay = 1) }) {
                Icon(Icons.Rounded.Add, contentDescription = "Agregar pago fijo", tint = colors.accent)
            }
        },
    ) {
        val payments = state.bills.filter { !it.bill.income }
        val incomes = state.bills.filter { it.bill.income }
        if (payments.isEmpty() && !state.loading) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.Schedule,
                    title = "Sin pagos fijos",
                    message = "Agrega lo que pagas cada mes (internet, celular, una cuota) y te aviso antes de que venza.",
                    actionLabel = "Agregar pago fijo",
                    onAction = { editing = BillEntity(name = "", dueDay = 1) },
                )
            }
        } else if (payments.isNotEmpty()) {
            item(key = "list") {
                GroupCard(Modifier.gutter()) {
                    payments.forEachIndexed { index, status ->
                        ListRow(
                            title = status.bill.name,
                            subtitle = billStatusText(status) + billShareText(status.bill),
                            leading = { BillBadge(status) },
                            trailing = Bills.share(status.bill)?.let { cents -> { Text(Money.format(cents), style = Type.money, color = colors.label) } },
                            showChevron = true,
                            divider = index < payments.lastIndex,
                            onClick = { editing = status.bill },
                        )
                        if (!status.paid) {
                            // Abre el registro del gasto ya llenado; al guardarlo el pago queda marcado.
                            TextAction("Registrar el pago de ${status.bill.name}") {
                                onEdit(
                                    EditorRequest(
                                        accountId = status.bill.accountId,
                                        amountCents = status.bill.amountCents,
                                        merchant = status.bill.name,
                                        categoryId = status.bill.categoryId,
                                        splitAmong = status.bill.sharedAmong,
                                    ),
                                )
                            }
                        }
                    }
                }
                Footnote("Se marcan como pagados solos cuando registras un gasto con ese nombre, esa subcategoría o ese monto exacto. Te aviso 3 días antes, el día anterior y el día que vencen.")
            }
        }

        if (state.upcoming.isNotEmpty()) {
            item(key = "upcoming-header") { SectionHeader("Lo que viene · 30 días") }
            item(key = "upcoming") {
                GroupCard(Modifier.gutter()) {
                    state.upcoming.forEach { payment ->
                        ListRow(
                            title = payment.label,
                            subtitle = when {
                                payment.date == null -> payment.detail
                                payment.overdue -> "${payment.detail} · venció el ${Dates.short(payment.date)}"
                                else -> "${payment.detail} · ${Dates.dayLabel(payment.date)}"
                            },
                            trailing = {
                                Text(
                                    payment.cents?.let(Money::format) ?: "Sin monto",
                                    style = Type.money,
                                    color = if (payment.overdue) colors.negative else colors.label,
                                )
                            },
                            divider = true,
                        )
                    }
                    ListRow(
                        title = "Total",
                        trailing = { Text(Money.format(state.upcoming.sumOf { it.cents ?: 0L }), style = Type.money, color = colors.label) },
                    )
                }
                Footnote("Pagos fijos sin pagar, lo que toca de la tarjeta y lo que debes a otras personas, en orden de fecha.")
            }
        }

        if (!state.loading) {
            item(key = "income-header") { SectionHeader("Ingresos fijos") }
            item(key = "income") {
                GroupCard(Modifier.gutter()) {
                    incomes.forEachIndexed { index, status ->
                        ListRow(
                            title = status.bill.name,
                            subtitle = billStatusText(status),
                            leading = { BillBadge(status) },
                            trailing = status.bill.amountCents?.let { cents -> { Text(Money.format(cents), style = Type.money, color = colors.positive) } },
                            showChevron = true,
                            divider = true,
                            onClick = { editing = status.bill },
                        )
                        if (!status.paid && status.daysLeft <= 3) {
                            TextAction("Ya me pagaron ${status.bill.name}") {
                                onEdit(
                                    EditorRequest(
                                        type = TxType.INCOME,
                                        accountId = status.bill.accountId,
                                        amountCents = status.bill.amountCents,
                                        merchant = status.bill.name,
                                        categoryId = status.bill.categoryId,
                                    ),
                                )
                            }
                        }
                    }
                    TextAction(if (incomes.isEmpty()) "Agregar mi sueldo u otro ingreso fijo" else "Agregar otro ingreso fijo") {
                        editing = BillEntity(name = "", dueDay = 1, income = true)
                    }
                }
                Footnote("Con tu sueldo y el día en que llega, el Resumen te dice cuánto puedes gastar por día hasta que te paguen. Ese día te pregunto si ya llegó.")
            }
        }
    }

    editing?.let { bill ->
        BillSheet(bill, if (bill.income) state.incomeCategories else state.categories, if (bill.income) state.accounts else state.payAccounts, onDismiss = { editing = null }, onSave = viewModel::save, onDelete = viewModel::delete)
    }
}

@Composable
private fun BillSheet(
    initial: BillEntity,
    categories: List<CategoryEntity>,
    accounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onSave: (BillEntity) -> Unit,
    onDelete: (Long) -> Unit,
) {
    val isNew = initial.id == 0L
    val income = initial.income
    val month = YearMonth.now().toString()
    var name by remember { mutableStateOf(initial.name) }
    var amount by remember { mutableStateOf(initial.amountCents?.let { "%d.%02d".format(it / 100, it % 100) }.orEmpty()) }
    var day by remember { mutableStateOf(if (isNew) "" else initial.dueDay.toString()) }
    var categoryId by remember { mutableStateOf(initial.categoryId) }
    var accountId by remember { mutableStateOf(initial.accountId) }
    var paid by remember { mutableStateOf(initial.paidMonth == month) }
    var among by remember { mutableStateOf(if (initial.sharedAmong > 1) initial.sharedAmong.toString() else "") }

    val dueDay = day.toIntOrNull()?.takeIf { it in 1..31 }
    val cents = if (amount.isBlank()) null else Money.parse(amount)
    val sharedAmong = if (income) 1 else among.toIntOrNull()?.coerceIn(1, 20) ?: 1
    // El ingreso necesita monto: con él se calcula cuánto se puede gastar.
    val valid = name.isNotBlank() && dueDay != null && (cents != null && cents > 0 || (amount.isBlank() && !income))

    val what = if (income) "ingreso fijo" else "pago fijo"
    val fields = listOf(name, amount, day, among, categoryId, accountId, paid)
    val initialFields = remember { fields }
    AppSheet(
        onDismiss = onDismiss,
        title = if (isNew) "Nuevo $what" else "Editar $what",
        dirty = fields != initialFields,
        footer = { close ->
            PrimaryButton("Guardar", enabled = valid) {
                onSave(
                    initial.copy(
                        name = name.trim(),
                        amountCents = cents,
                        dueDay = dueDay ?: 1,
                        categoryId = categoryId,
                        accountId = accountId,
                        sharedAmong = sharedAmong,
                        paidMonth = if (paid) month else initial.paidMonth?.takeIf { it != month },
                    ),
                )
                close()
            }
        },
    ) { close ->
        AppTextField(name, { name = it.take(30) }, if (income) "Nombre (por ejemplo: Sueldo)" else "Nombre (por ejemplo: Claro, MiFibra)")
        Spacer(Modifier.height(Spacing.sm))
        AppTextField(amount, { amount = it }, if (income) "Cuánto recibes" else "Monto total (opcional)", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
        if (!income) {
            Spacer(Modifier.height(Spacing.sm))
            AppTextField(among, { among = it.filter(Char::isDigit).take(2) }, "Entre cuántas personas se paga (opcional)", keyboardType = KeyboardType.Number)
            Footnote(
                if (sharedAmong > 1 && cents != null && cents > 0) "Tu parte: ${Money.format(Bills.share(cents, sharedAmong))} de ${Money.format(cents)}. Lo demás queda como plata que te deben."
                else "Déjalo vacío si lo pagas solo tú. Si lo comparten 3, pon 3 y el monto total.",
                Modifier.padding(bottom = Spacing.xs),
            )
        }
        Spacer(Modifier.height(Spacing.sm))
        AppTextField(day, { day = it.filter(Char::isDigit).take(2) }, if (income) "Día del mes en que te pagan" else "Día del mes en que vence", keyboardType = KeyboardType.Number)
        Footnote(if (income) "Del 1 al 31. Si te pagan a fin de mes, pon 31." else "Del 1 al 31. Si vence a fin de mes, pon 31.", Modifier.padding(bottom = Spacing.xs))
        if (accounts.isNotEmpty()) {
            Text(if (income) "Cuenta donde entra" else "Cuenta con que lo pagas (opcional)", style = Type.footnote, color = Ui.colors.secondaryLabel, modifier = Modifier.padding(top = Spacing.md, bottom = Spacing.sm))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                accounts.forEach { account ->
                    // En un pago se puede quitar la cuenta tocándola otra vez.
                    Chip(account.name, selected = accountId == account.id) { accountId = if (!income && accountId == account.id) null else account.id }
                }
            }
        }
        Text("Categoría", style = Type.footnote, color = Ui.colors.secondaryLabel, modifier = Modifier.padding(top = Spacing.md, bottom = Spacing.sm))
        CategoryPicker(categories, categoryId, { categoryId = it })
        if (!isNew) {
            Spacer(Modifier.height(Spacing.lg))
            Chip(if (income) "Ya llegó este mes" else "Ya lo pagué este mes", selected = paid) { paid = !paid }
        }
        if (!isNew) {
            TextAction("Eliminar $what", color = Ui.colors.negative) {
                onDelete(initial.id)
                close()
            }
        }
    }
}
