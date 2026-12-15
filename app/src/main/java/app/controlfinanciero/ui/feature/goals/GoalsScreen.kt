package app.controlfinanciero.ui.feature.goals

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Flag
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.db.GoalEntity
import app.controlfinanciero.domain.GoalPlan
import app.controlfinanciero.domain.Insights
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.ui.designsystem.AppTextField
import app.controlfinanciero.ui.designsystem.EmptyState
import app.controlfinanciero.ui.designsystem.Footnote
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.ListRow
import app.controlfinanciero.ui.designsystem.PrimaryButton
import app.controlfinanciero.ui.designsystem.ProgressTrack
import app.controlfinanciero.ui.designsystem.ScreenScaffold
import app.controlfinanciero.ui.designsystem.Segmented
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.TextAction
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.gutter
import app.controlfinanciero.ui.designsystem.pressable
import app.controlfinanciero.ui.feature.editor.DatePickerSheet
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class GoalsState(val loading: Boolean = true, val goals: List<Pair<GoalEntity, GoalPlan>> = emptyList()) {
    val savedCents: Long get() = goals.sumOf { it.first.savedCents }
}

@HiltViewModel
class GoalsViewModel @Inject constructor(private val repository: FinanceRepository) : ViewModel() {
    val state: StateFlow<GoalsState> = repository.goals
        .map { goals -> GoalsState(loading = false, goals = goals.map { it to Insights.goalPlan(it, LocalDate.now()) }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GoalsState())

    fun save(goal: GoalEntity) = viewModelScope.launch { repository.saveGoal(goal) }
    fun delete(goal: GoalEntity) = viewModelScope.launch { repository.deleteGoal(goal.id) }
}

/** Texto corto del estado de una meta: cuánto falta y cuánto guardar por mes. */
fun goalHint(plan: GoalPlan): String = when {
    plan.remainingCents == 0L -> "¡Meta cumplida!"
    plan.overdue -> "Faltan ${Money.format(plan.remainingCents)} · la fecha ya pasó"
    plan.perMonthCents != null && plan.monthsLeft == 1 -> "Faltan ${Money.format(plan.remainingCents)} este mes"
    plan.perMonthCents != null -> "Faltan ${Money.format(plan.remainingCents)} · guarda ${Money.format(plan.perMonthCents)} al mes"
    else -> "Faltan ${Money.format(plan.remainingCents)}"
}

@Composable
fun GoalsScreen(onBack: () -> Unit, viewModel: GoalsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var editing by remember { mutableStateOf<GoalEntity?>(null) }
    var adding by remember { mutableStateOf<GoalEntity?>(null) }

    ScreenScaffold(
        title = "Metas",
        onBack = onBack,
        help = "Una meta es plata que apartas para algo. Lo guardado sigue en tus cuentas, pero deja de contar como \"Libre para gastar\".\n\n" +
            "Con una fecha, la app te dice cuánto guardar cada mes para llegar a tiempo.",
        actions = {
            IconButton(onClick = { editing = GoalEntity(name = "", targetCents = 0) }) {
                Icon(Icons.Rounded.Add, contentDescription = "Nueva meta", tint = colors.accent)
            }
        },
    ) {
        if (!state.loading && state.goals.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.Flag,
                    title = "Ponle nombre a tu ahorro",
                    message = "Un fondo de emergencia, un viaje, una laptop. Lo que guardes para una meta deja de contarse como libre para gastar.",
                    actionLabel = "Crear meta",
                    onAction = { editing = GoalEntity(name = "", targetCents = 0) },
                )
            }
            return@ScreenScaffold
        }
        items(state.goals.size, key = { state.goals[it].first.id }) { index ->
            val (goal, plan) = state.goals[index]
            GroupCard(Modifier.gutter().padding(bottom = Spacing.md)) {
                Column(Modifier.pressable { editing = goal }.padding(Spacing.lg)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(goal.name, style = Type.headline, color = colors.label, modifier = Modifier.weight(1f))
                        Text("${(plan.fraction * 100).toInt()} %", style = Type.subhead, color = colors.secondaryLabel)
                    }
                    Text(
                        text = "${Money.format(goal.savedCents)} de ${Money.format(goal.targetCents)}",
                        style = Type.money,
                        color = colors.label,
                        modifier = Modifier.padding(top = Spacing.xs, bottom = Spacing.sm),
                    )
                    ProgressTrack(plan.fraction, if (plan.remainingCents == 0L) colors.positive else colors.accent)
                    Text(
                        text = goalHint(plan) + (goal.dueEpochDay?.let { " · para el ${Dates.short(LocalDate.ofEpochDay(it))}" } ?: ""),
                        style = Type.footnote,
                        color = if (plan.overdue) colors.warning else colors.secondaryLabel,
                        modifier = Modifier.padding(top = Spacing.sm),
                    )
                }
                if (plan.remainingCents > 0) {
                    TextAction("Guardar para esta meta") { adding = goal }
                }
            }
        }
        item(key = "note") {
            Footnote("Lo guardado sigue en tus cuentas: la app solo lo aparta para que no lo cuentes como libre. Total apartado: ${Money.format(state.savedCents)}.")
        }
    }

    editing?.let { goal ->
        GoalSheet(goal, onDismiss = { editing = null }, onSave = viewModel::save, onDelete = { viewModel.delete(goal) })
    }
    adding?.let { goal ->
        ContributeSheet(goal, onDismiss = { adding = null }) { cents -> viewModel.save(goal.copy(savedCents = goal.savedCents + cents)) }
    }
}

@Composable
private fun GoalSheet(initial: GoalEntity, onDismiss: () -> Unit, onSave: (GoalEntity) -> Unit, onDelete: () -> Unit) {
    val isNew = initial.id == 0L
    var name by remember { mutableStateOf(initial.name) }
    var target by remember { mutableStateOf(if (initial.targetCents > 0) Money.format(initial.targetCents).removePrefix("S/ ") else "") }
    var saved by remember { mutableStateOf(if (initial.savedCents > 0) Money.format(initial.savedCents).removePrefix("S/ ") else "") }
    var due by remember { mutableStateOf(initial.dueEpochDay?.let(LocalDate::ofEpochDay)) }
    var picking by remember { mutableStateOf(false) }
    val targetCents = Money.parse(target)
    val savedCents = if (saved.isBlank()) 0L else Money.parse(saved)
    val valid = name.isNotBlank() && targetCents != null && targetCents > 0 && savedCents != null
    val fields = listOf(name, target, saved, due)
    val initialFields = remember { fields }

    AppSheet(
        onDismiss = onDismiss,
        title = if (isNew) "Nueva meta" else "Editar meta",
        dirty = fields != initialFields,
        footer = { close ->
            PrimaryButton("Guardar", enabled = valid) {
                onSave(initial.copy(name = name.trim(), targetCents = targetCents ?: 0, savedCents = savedCents ?: 0, dueEpochDay = due?.toEpochDay()))
                close()
            }
        },
    ) { close ->
        AppTextField(name, { name = it.take(30) }, "Para qué es")
        Spacer(Modifier.height(Spacing.md))
        AppTextField(target, { target = it }, "Cuánto necesitas", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
        Spacer(Modifier.height(Spacing.md))
        AppTextField(saved, { saved = it }, "Cuánto ya tienes guardado (opcional)", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
        Spacer(Modifier.height(Spacing.md))
        GroupCard {
            ListRow(
                title = "Para cuándo",
                trailing = { Text(due?.let { Dates.dayLabel(it) } ?: "Sin fecha", style = Type.body, color = Ui.colors.accent) },
                onClick = { picking = true },
            )
        }
        if (due != null) TextAction("Quitar la fecha") { due = null }
        if (!isNew) {
            TextAction("Eliminar meta", color = Ui.colors.negative) {
                onDelete()
                close()
            }
        }
    }
    if (picking) {
        DatePickerSheet(initial = due ?: LocalDate.now().plusMonths(6), onPick = { due = it }, onDismiss = { picking = false })
    }
}

@Composable
private fun ContributeSheet(goal: GoalEntity, onDismiss: () -> Unit, onConfirm: (Long) -> Unit) {
    var amount by remember { mutableStateOf("") }
    var taking by remember { mutableStateOf(false) }
    val cents = Money.parse(amount)
    val valid = cents != null && cents > 0 && (!taking || cents <= goal.savedCents)

    AppSheet(
        onDismiss = onDismiss,
        title = goal.name,
        dirty = amount.isNotBlank(),
        footer = { close ->
            PrimaryButton(if (taking) "Sacar" else "Guardar", enabled = valid) {
                onConfirm(if (taking) -(cents ?: 0) else (cents ?: 0))
                close()
            }
        },
    ) {
        Segmented(listOf("Guardar más", "Sacar"), if (taking) 1 else 0) { taking = it == 1 }
        Spacer(Modifier.height(Spacing.md))
        AppTextField(amount, { amount = it }, "Cuánto", keyboardType = KeyboardType.Decimal, prefix = "S/ ")
        Footnote(
            if (taking) "Tienes ${Money.format(goal.savedCents)} guardados. Lo que saques vuelve a contar como libre."
            else "No mueve plata entre cuentas: solo la aparta de lo libre para gastar.",
        )
    }
}
