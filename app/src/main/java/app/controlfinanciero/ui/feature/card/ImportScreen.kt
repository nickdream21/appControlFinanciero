package app.controlfinanciero.ui.feature.card

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.capture.StatementInbox
import app.controlfinanciero.capture.StatementItem
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.ui.designsystem.Chip
import app.controlfinanciero.ui.designsystem.EmptyState
import app.controlfinanciero.ui.designsystem.Footnote
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.ListRow
import app.controlfinanciero.ui.designsystem.PrimaryButton
import app.controlfinanciero.ui.designsystem.ScreenScaffold
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.gutter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

data class ImportLine(val item: StatementItem, val alreadyThere: Boolean, val selected: Boolean)

data class ImportState(
    val loading: Boolean = true,
    val cards: List<AccountEntity> = emptyList(),
    val card: AccountEntity? = null,
    val lines: List<ImportLine> = emptyList(),
    val paymentsSkipped: Int = 0,
) {
    val chosen: List<StatementItem> get() = lines.filter { it.selected }.map { it.item }
}

@HiltViewModel
class ImportViewModel @Inject constructor(
    private val repository: FinanceRepository,
    private val inbox: StatementInbox,
) : ViewModel() {
    private val cardId = MutableStateFlow<Long?>(null)

    /** Lo que el usuario marcó o desmarcó a mano, por posición en la lista. */
    private val overrides = MutableStateFlow<Map<Int, Boolean>>(emptyMap())

    val state: StateFlow<ImportState> = combine(
        repository.accounts,
        repository.transactions,
        repository.plans,
        inbox.pending,
        combine(cardId, overrides, ::Pair),
    ) { accounts, txs, plans, statement, (cardId, overrides) ->
        val cards = accounts.filter { it.type == AccountType.CREDIT_CARD && !it.archived }
        val card = cards.firstOrNull { it.id == cardId } ?: cards.firstOrNull()
        val onCard = txs.filter { it.accountId == card?.id }
        val lines = statement?.items.orEmpty().mapIndexed { index, item ->
            // Ya está si hay un consumo del mismo monto en fecha cercana, o una compra en cuotas por ese total.
            val there = onCard.any {
                it.amountCents == item.cents && abs(Dates.toDate(it.occurredAt).toEpochDay() - item.date.toEpochDay()) <= NEAR_DAYS
            } || plans.any { it.accountId == card?.id && it.totalCents == item.cents }
            ImportLine(item, there, overrides[index] ?: !there)
        }
        ImportState(false, cards, card, lines, statement?.paymentsSkipped ?: 0)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ImportState())

    fun selectCard(id: Long) {
        cardId.value = id
        overrides.value = emptyMap()
    }

    fun toggle(index: Int, selected: Boolean) { overrides.value += index to selected }

    fun import(onDone: () -> Unit) = viewModelScope.launch {
        val current = state.value
        val card = current.card ?: return@launch
        repository.importStatement(card.id, current.chosen)
        inbox.clear()
        onDone()
    }

    fun discard() = inbox.clear()

    private companion object {
        const val NEAR_DAYS = 3L
    }
}

@Composable
fun ImportScreen(onBack: () -> Unit, onAddCard: () -> Unit, viewModel: ImportViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    val close = {
        viewModel.discard()
        onBack()
    }

    ScreenScaffold(title = "Importar consumos", onBack = close) {
        val card = state.card
        if (state.loading) return@ScreenScaffold
        if (card == null) {
            item(key = "no-card") {
                EmptyState(
                    icon = Icons.Rounded.CreditCard,
                    title = "Primero agrega tu tarjeta",
                    message = "Los consumos de la captura se registran en una tarjeta de crédito.",
                    actionLabel = "Agregar tarjeta",
                    onAction = onAddCard,
                )
            }
            return@ScreenScaffold
        }
        if (state.lines.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.CreditCard,
                    title = "No hay consumos por importar",
                    message = "Comparte con \"Registrar gasto\" una captura de la lista de consumos de tu tarjeta.",
                )
            }
            return@ScreenScaffold
        }

        if (state.cards.size > 1) {
            item(key = "cards") {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()).gutter().padding(bottom = Spacing.md),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    state.cards.forEach { Chip(it.name, selected = it.id == card.id) { viewModel.selectCard(it.id) } }
                }
            }
        }

        item(key = "lines") {
            GroupCard(Modifier.gutter()) {
                state.lines.forEachIndexed { index, line ->
                    val item = line.item
                    ListRow(
                        title = item.merchant,
                        subtitle = buildList {
                            add(Dates.short(item.date))
                            if (item.installments > 1) add("Cuota ${item.installmentNumber}/${item.installments}")
                            if (item.pending) add("Pendiente en el banco")
                            if (line.alreadyThere) add("Ya registrado")
                        }.joinToString(" · "),
                        leading = {
                            Checkbox(
                                checked = line.selected,
                                onCheckedChange = { viewModel.toggle(index, it) },
                                colors = CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = colors.secondaryLabel),
                            )
                        },
                        trailing = { Text(Money.format(item.cents), style = Type.money, color = colors.label) },
                        divider = index < state.lines.lastIndex,
                        onClick = { viewModel.toggle(index, !line.selected) },
                    )
                }
            }
            Footnote(
                buildString {
                    append("Se registran en ${card.name}. Los que ya tenías salen desmarcados para no duplicarlos.")
                    if (state.paymentsSkipped > 0) {
                        append(" Los pagos a la tarjeta no se importan: regístralos con \"Registrar pago\".")
                    }
                },
            )
        }

        item(key = "action") {
            val chosen = state.chosen
            PrimaryButton(
                text = if (chosen.isEmpty()) "Nada que agregar" else "Agregar ${chosen.size} · ${Money.format(chosen.sumOf { it.cents })}",
                modifier = Modifier.gutter().padding(top = Spacing.lg),
                enabled = chosen.isNotEmpty(),
            ) { viewModel.import(onBack) }
        }
    }
}
