package app.controlfinanciero.ui.feature.people

import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Group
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.Ledger
import app.controlfinanciero.domain.People
import app.controlfinanciero.domain.PersonDebt
import app.controlfinanciero.domain.TxRow
import app.controlfinanciero.ui.designsystem.AppIcons
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.ui.designsystem.AppTextField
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
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.TextAction
import app.controlfinanciero.ui.designsystem.TxRowItem
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.gutter
import app.controlfinanciero.ui.feature.editor.EditorRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PeopleState(
    val loading: Boolean = true,
    val debts: List<PersonDebt> = emptyList(),
    val owedToMeCents: Long = 0,
    val iOweCents: Long = 0,
    /** Cuentas con plata propia, para elegir dónde entra o de dónde sale un pago. */
    val moneyAccounts: List<AccountEntity> = emptyList(),
    /** Últimos movimientos con cada persona, por id de su cuenta. */
    val history: Map<Long, List<TxRow>> = emptyMap(),
)

@HiltViewModel
class PeopleViewModel @Inject constructor(private val repository: FinanceRepository) : ViewModel() {
    val state: StateFlow<PeopleState> = combine(repository.accounts, repository.transactions, repository.categories) { accounts, txs, categories ->
        val now = System.currentTimeMillis()
        val debts = People.debts(accounts, Ledger.balances(accounts, txs, now))
        val ids = debts.mapTo(HashSet()) { it.account.id }
        val confirmed = txs.filter { it.status == TxStatus.CONFIRMED && it.occurredAt <= now }
        PeopleState(
            loading = false,
            debts = debts,
            owedToMeCents = debts.filter { it.balanceCents > 0 }.sumOf { it.balanceCents },
            iOweCents = -debts.filter { it.balanceCents < 0 }.sumOf { it.balanceCents },
            moneyAccounts = accounts.filter { !it.archived && it.type.holdsMoney },
            history = ids.associateWith { id ->
                Ledger.rows(confirmed.filter { it.accountId == id || it.toAccountId == id }.take(20), categories, accounts)
            },
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PeopleState())

    fun settle(person: AccountEntity, moneyAccountId: Long, cents: Long, theyPaid: Boolean) =
        viewModelScope.launch { repository.settleDebt(person, moneyAccountId, cents, theyPaid) }

    fun addPerson(name: String, balanceCents: Long) = viewModelScope.launch {
        repository.saveAccount(
            AccountEntity(name = name, type = AccountType.PERSON, initialBalanceCents = balanceCents, color = 0xFFFF9F0A, sortOrder = 100),
        )
    }
}

/** "Te debe S/ 28.34", "Le debes S/ 100.00", "Sin deudas entre ustedes". */
fun debtText(debt: PersonDebt): String = when {
    debt.balanceCents > 0 -> "Te debe ${Money.format(debt.balanceCents)}"
    debt.balanceCents < 0 -> "Le debes ${Money.format(-debt.balanceCents)}"
    else -> "Sin deudas entre ustedes"
}

@Composable
fun PeopleScreen(onBack: () -> Unit, onEdit: (EditorRequest) -> Unit, viewModel: PeopleViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    val context = LocalContext.current
    var adding by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf<PersonDebt?>(null) }
    var detail by remember { mutableStateOf<Long?>(null) }

    ScreenScaffold(
        title = "Deudas",
        onBack = onBack,
        actions = {
            IconButton(onClick = { adding = true }) {
                Icon(Icons.Rounded.Add, contentDescription = "Agregar persona", tint = colors.accent)
            }
        },
    ) {
        if (state.debts.isEmpty()) {
            if (!state.loading) {
                item(key = "empty") {
                    EmptyState(
                        icon = Icons.Rounded.Group,
                        title = "Nadie te debe ni le debes a nadie",
                        message = "Agrega a una persona para llevar lo que te debe o lo que le debes. Al repartir un gasto también aparece aquí.",
                        actionLabel = "Agregar persona",
                        onAction = { adding = true },
                    )
                }
            }
            return@ScreenScaffold
        }
        item(key = "totals") {
            GroupCard(Modifier.gutter()) {
                ListRow(
                    title = "Te deben",
                    trailing = { Text(Money.format(state.owedToMeCents), style = Type.money, color = if (state.owedToMeCents > 0) colors.positive else colors.label) },
                    divider = true,
                )
                ListRow(
                    title = "Debes",
                    subtitle = if (state.iOweCents > 0) "Ya está descontado de lo libre para gastar" else null,
                    trailing = { Text(Money.format(state.iOweCents), style = Type.money, color = if (state.iOweCents > 0) colors.negative else colors.label) },
                )
            }
        }
        item(key = "people-header") { SectionHeader("Personas") }
        state.debts.forEach { debt ->
            item(key = "person-${debt.account.id}") {
                GroupCard(Modifier.gutter().padding(bottom = Spacing.md)) {
                    ListRow(
                        title = debt.account.name,
                        subtitle = debtText(debt),
                        leading = { IconBadge(AppIcons.account(AccountType.PERSON), Color(debt.account.color)) },
                        trailing = {
                            Text(
                                Money.format(kotlin.math.abs(debt.balanceCents)),
                                style = Type.money,
                                color = when {
                                    debt.balanceCents > 0 -> colors.positive
                                    debt.balanceCents < 0 -> colors.negative
                                    else -> colors.secondaryLabel
                                },
                            )
                        },
                        showChevron = true,
                        onClick = { detail = debt.account.id },
                    )
                    if (debt.balanceCents != 0L) {
                        Row(Modifier.fillMaxWidth()) {
                            TextAction(if (debt.balanceCents > 0) "Ya me pagó" else "Ya le pagué", Modifier.weight(1f)) { settling = debt }
                            if (debt.balanceCents > 0) {
                                TextAction("Cobrarle", Modifier.weight(1f)) {
                                    val send = Intent(Intent.ACTION_SEND)
                                        .setType("text/plain")
                                        .putExtra(Intent.EXTRA_TEXT, People.reminderText(debt.account.name, debt.balanceCents))
                                    context.startActivity(Intent.createChooser(send, "Enviar recordatorio"))
                                }
                            }
                        }
                    }
                }
            }
        }
        item(key = "note") {
            Footnote("\"Ya me pagó\" y \"Ya le pagué\" registran la transferencia solos. \"Cobrarle\" abre WhatsApp u otra app con el mensaje listo. Toca a una persona para ver su historial.")
        }
    }

    if (adding) PersonSheet(onDismiss = { adding = false }, onSave = viewModel::addPerson)
    settling?.let { debt ->
        SettleSheet(debt, state.moneyAccounts, onDismiss = { settling = null }) { accountId, cents ->
            viewModel.settle(debt.account, accountId, cents, theyPaid = debt.balanceCents > 0)
        }
    }
    state.debts.firstOrNull { it.account.id == detail }?.let { debt ->
        AppSheet(onDismiss = { detail = null }, title = debt.account.name) { close ->
            Text(debtText(debt), style = Type.subhead, color = colors.secondaryLabel, modifier = Modifier.padding(bottom = Spacing.md))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                PrimaryButton("Le presté", Modifier.weight(1f)) {
                    onEdit(EditorRequest(type = TxType.TRANSFER, toAccountId = debt.account.id))
                    close()
                }
                PrimaryButton("Me prestó", Modifier.weight(1f), color = colors.label.copy(alpha = 0.82f)) {
                    onEdit(EditorRequest(type = TxType.TRANSFER, accountId = debt.account.id))
                    close()
                }
            }
            Spacer(Modifier.height(Spacing.lg))
            val rows = state.history[debt.account.id].orEmpty()
            if (rows.isEmpty()) {
                Footnote("Todavía no hay movimientos con ${debt.account.name}.")
            } else {
                GroupCard {
                    rows.forEachIndexed { index, row ->
                        TxRowItem(row, divider = index < rows.lastIndex) {
                            onEdit(EditorRequest(txId = row.tx.id))
                            close()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettleSheet(debt: PersonDebt, accounts: List<AccountEntity>, onDismiss: () -> Unit, onConfirm: (Long, Long) -> Unit) {
    val theyPaid = debt.balanceCents > 0
    val owed = kotlin.math.abs(debt.balanceCents)
    var amount by remember { mutableStateOf("%d.%02d".format(owed / 100, owed % 100)) }
    var accountId by remember { mutableStateOf(accounts.firstOrNull()?.id) }
    val cents = Money.parse(amount)

    AppSheet(onDismiss = onDismiss, title = if (theyPaid) "${debt.account.name} ya me pagó" else "Ya le pagué a ${debt.account.name}") { close ->
        AppTextField(amount, { amount = it }, "Cuánto", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
        Footnote(
            when {
                cents == null || cents <= 0 -> "Escribe el monto."
                cents < owed -> "Pago parcial: quedan ${Money.format(owed - cents)} pendientes."
                cents > owed -> "Es más de lo pendiente (${Money.format(owed)}): la diferencia queda a favor de ${if (theyPaid) "esa persona" else "ti"}."
                else -> "Con esto la deuda queda en cero."
            },
            Modifier.padding(bottom = Spacing.xs),
        )
        Text(
            if (theyPaid) "¿A qué cuenta entró?" else "¿De qué cuenta salió?",
            style = Type.footnote,
            color = Ui.colors.secondaryLabel,
            modifier = Modifier.padding(top = Spacing.md, bottom = Spacing.sm),
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            accounts.forEach { account -> Chip(account.name, selected = accountId == account.id) { accountId = account.id } }
        }
        Spacer(Modifier.height(Spacing.xl))
        PrimaryButton("Registrar", enabled = cents != null && cents > 0 && accountId != null) {
            onConfirm(accountId ?: return@PrimaryButton, cents ?: return@PrimaryButton)
            close()
        }
    }
}

@Composable
private fun PersonSheet(onDismiss: () -> Unit, onSave: (String, Long) -> Unit) {
    var name by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var iOwe by remember { mutableStateOf(false) }
    val cents = if (amount.isBlank()) 0L else Money.parse(amount)

    AppSheet(onDismiss = onDismiss, title = "Nueva persona") { close ->
        AppTextField(name, { name = it.take(30) }, "Nombre")
        Spacer(Modifier.height(Spacing.md))
        Segmented(listOf("Me debe", "Le debo"), if (iOwe) 1 else 0) { iOwe = it == 1 }
        Spacer(Modifier.height(Spacing.md))
        AppTextField(amount, { amount = it }, "Cuánto (opcional)", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
        Footnote("Es la deuda que ya existe hoy. Los préstamos y pagos nuevos se anotan después desde su ficha.")
        Spacer(Modifier.height(Spacing.xl))
        PrimaryButton("Guardar", enabled = name.isNotBlank() && cents != null) {
            onSave(name.trim(), if (iOwe) -(cents ?: 0L) else (cents ?: 0L))
            close()
        }
    }
}
