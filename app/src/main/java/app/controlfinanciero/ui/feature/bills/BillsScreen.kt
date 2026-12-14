package app.controlfinanciero.ui.feature.bills

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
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
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.domain.BillStatus
import app.controlfinanciero.domain.Bills
import app.controlfinanciero.domain.CategoryTree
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
)

@HiltViewModel
class BillsViewModel @Inject constructor(private val repository: FinanceRepository) : ViewModel() {
    val state: StateFlow<BillsState> = combine(repository.bills, repository.transactions, repository.categories) { bills, txs, categories ->
        BillsState(
            loading = false,
            bills = Bills.statuses(bills, txs, CategoryTree.parents(categories), LocalDate.now()),
            categories = categories.filter { it.kind == CategoryKind.EXPENSE && !it.archived },
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BillsState())

    fun save(bill: BillEntity) = viewModelScope.launch { repository.saveBill(bill) }
    fun delete(id: Long) = viewModelScope.launch { repository.deleteBill(id) }
}

/** Texto corto del estado: "Pagado", "Vence el 12 · en 3 días", "Venció el 5 · sin pagar". */
fun billStatusText(status: BillStatus): String {
    val day = status.due.dayOfMonth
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
        actions = {
            IconButton(onClick = { editing = BillEntity(name = "", dueDay = 1) }) {
                Icon(Icons.Rounded.Add, contentDescription = "Agregar pago fijo", tint = colors.accent)
            }
        },
    ) {
        if (state.bills.isEmpty() && !state.loading) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.Schedule,
                    title = "Sin pagos fijos",
                    message = "Agrega lo que pagas cada mes (internet, celular, una cuota) y te aviso antes de que venza.",
                    actionLabel = "Agregar pago fijo",
                    onAction = { editing = BillEntity(name = "", dueDay = 1) },
                )
            }
        } else {
            item(key = "list") {
                GroupCard(Modifier.gutter()) {
                    state.bills.forEachIndexed { index, status ->
                        ListRow(
                            title = status.bill.name,
                            subtitle = billStatusText(status) + billShareText(status.bill),
                            leading = { BillBadge(status) },
                            trailing = Bills.share(status.bill)?.let { cents -> { Text(Money.format(cents), style = Type.money, color = colors.label) } },
                            showChevron = true,
                            divider = index < state.bills.lastIndex,
                            onClick = { editing = status.bill },
                        )
                        if (!status.paid) {
                            // Abre el registro del gasto ya llenado; al guardarlo el pago queda marcado.
                            TextAction("Registrar el pago de ${status.bill.name}") {
                                onEdit(
                                    EditorRequest(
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
    }

    editing?.let { bill ->
        BillSheet(bill, state.categories, onDismiss = { editing = null }, onSave = viewModel::save, onDelete = viewModel::delete)
    }
}

@Composable
private fun BillSheet(
    initial: BillEntity,
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (BillEntity) -> Unit,
    onDelete: (Long) -> Unit,
) {
    val isNew = initial.id == 0L
    val month = YearMonth.now().toString()
    var name by remember { mutableStateOf(initial.name) }
    var amount by remember { mutableStateOf(initial.amountCents?.let { "%d.%02d".format(it / 100, it % 100) }.orEmpty()) }
    var day by remember { mutableStateOf(if (isNew) "" else initial.dueDay.toString()) }
    var categoryId by remember { mutableStateOf(initial.categoryId) }
    var paid by remember { mutableStateOf(initial.paidMonth == month) }
    var among by remember { mutableStateOf(if (initial.sharedAmong > 1) initial.sharedAmong.toString() else "") }

    val dueDay = day.toIntOrNull()?.takeIf { it in 1..31 }
    val cents = if (amount.isBlank()) null else Money.parse(amount)
    val sharedAmong = among.toIntOrNull()?.coerceIn(1, 20) ?: 1
    val valid = name.isNotBlank() && dueDay != null && (amount.isBlank() || (cents != null && cents > 0))

    AppSheet(onDismiss = onDismiss, title = if (isNew) "Nuevo pago fijo" else "Editar pago fijo") { close ->
        AppTextField(name, { name = it.take(30) }, "Nombre (por ejemplo: Claro, MiFibra)")
        Spacer(Modifier.height(Spacing.sm))
        AppTextField(amount, { amount = it }, "Monto total (opcional)", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
        Spacer(Modifier.height(Spacing.sm))
        AppTextField(among, { among = it.filter(Char::isDigit).take(2) }, "Entre cuántas personas se paga (opcional)", keyboardType = KeyboardType.Number)
        Footnote(
            if (sharedAmong > 1 && cents != null && cents > 0) "Tu parte: ${Money.format(Bills.share(cents, sharedAmong))} de ${Money.format(cents)}. Lo demás queda como plata que te deben."
            else "Déjalo vacío si lo pagas solo tú. Si lo comparten 3, pon 3 y el monto total.",
            Modifier.padding(bottom = Spacing.xs),
        )
        Spacer(Modifier.height(Spacing.sm))
        AppTextField(day, { day = it.filter(Char::isDigit).take(2) }, "Día del mes en que vence", keyboardType = KeyboardType.Number)
        Footnote("Del 1 al 31. Si vence a fin de mes, pon 31.", Modifier.padding(bottom = Spacing.xs))
        Text("Categoría", style = Type.footnote, color = Ui.colors.secondaryLabel, modifier = Modifier.padding(top = Spacing.md, bottom = Spacing.sm))
        CategoryPicker(categories, categoryId, { categoryId = it })
        if (!isNew) {
            Spacer(Modifier.height(Spacing.lg))
            Chip("Ya lo pagué este mes", selected = paid) { paid = !paid }
        }
        Spacer(Modifier.height(Spacing.xl))
        PrimaryButton("Guardar", enabled = valid) {
            onSave(
                initial.copy(
                    name = name.trim(),
                    amountCents = cents,
                    dueDay = dueDay ?: 1,
                    categoryId = categoryId,
                    sharedAmong = sharedAmong,
                    paidMonth = if (paid) month else initial.paidMonth?.takeIf { it != month },
                ),
            )
            close()
        }
        if (!isNew) {
            TextAction("Eliminar pago fijo", color = Ui.colors.negative) {
                onDelete(initial.id)
                close()
            }
        }
    }
}
