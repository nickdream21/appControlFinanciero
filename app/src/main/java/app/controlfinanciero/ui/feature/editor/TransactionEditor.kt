package app.controlfinanciero.ui.feature.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.capture.CaptureRepository
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TripEntity
import app.controlfinanciero.domain.GeoPoint
import app.controlfinanciero.domain.Trips
import app.controlfinanciero.domain.point
import app.controlfinanciero.location.LocationProvider
import app.controlfinanciero.location.PlaceResolver
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.ui.designsystem.ToggleRow
import app.controlfinanciero.ui.feature.places.MapPointPicker
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.layout.Column
import app.controlfinanciero.data.db.TxSource
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.ui.designsystem.AppIcons
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.ui.designsystem.AppTextField
import app.controlfinanciero.domain.Channels
import app.controlfinanciero.ui.designsystem.CategoryPicker
import app.controlfinanciero.ui.designsystem.Chip
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.ListRow
import app.controlfinanciero.ui.designsystem.PrimaryButton
import app.controlfinanciero.ui.designsystem.Segmented
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.TextAction
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import javax.inject.Inject

/** Qué debe abrir el editor: un movimiento existente o uno nuevo con valores sugeridos. */
data class EditorRequest(
    val txId: Long? = null,
    val type: TxType = TxType.EXPENSE,
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val amountCents: Long? = null,
    val merchant: String? = null,
    val categoryId: Long? = null,
    /** Aviso no reconocido que este movimiento resuelve. */
    val rawId: Long? = null,
    val nonce: Long = System.nanoTime(),
)

data class EditorState(
    val loaded: Boolean = false,
    val editing: TransactionEntity? = null,
    val type: TxType = TxType.EXPENSE,
    /** Monto como dígitos de céntimos: "1250" es S/ 12.50. */
    val digits: String = "",
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    /** Medio: Yape, Plin, Tarjeta… */
    val channel: String? = null,
    val merchant: String = "",
    val note: String = "",
    val date: LocalDate = LocalDate.now(),
    val installments: Int = 1,
    val accounts: List<AccountEntity> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    /** Ubicación elegida o ya guardada. En uno nuevo sin elegir, se toma la actual al guardar. */
    val point: GeoPoint? = null,
    val placeName: String? = null,
    /** El usuario quitó la ubicación a propósito: no se debe volver a tomar al guardar. */
    val locationCleared: Boolean = false,
    val autoLocation: Boolean = false,
    val locating: Boolean = false,
    val saving: Boolean = false,
    val trips: List<TripEntity> = emptyList(),
    val tripExcluded: Boolean = false,
) {
    val trip: TripEntity? get() = if (type == TxType.EXPENSE) Trips.tripOn(date.toEpochDay(), trips) else null
    val locationLabel: String
        get() = when {
            locating -> "Buscando…"
            placeName != null -> placeName
            point != null -> "Ubicación guardada"
            editing == null && autoLocation && !locationCleared && date == LocalDate.now() -> "Se tomará al guardar"
            else -> "Sin ubicación"
        }
    val amountCents: Long get() = digits.toLongOrNull() ?: 0L
    val account: AccountEntity? get() = accounts.firstOrNull { it.id == accountId }
    val visibleCategories: List<CategoryEntity>
        get() {
            val kind = if (type == TxType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
            return categories.filter { it.kind == kind && (!it.archived || it.id == categoryId) }
        }
    val canUseInstallments: Boolean
        get() = editing == null && type == TxType.EXPENSE && account?.type == AccountType.CREDIT_CARD
    val canSave: Boolean
        get() = amountCents > 0 && accountId != null &&
            (type != TxType.TRANSFER || (toAccountId != null && toAccountId != accountId))
}

@HiltViewModel
class EditorViewModel @Inject constructor(
    private val repository: FinanceRepository,
    private val capture: CaptureRepository,
    private val location: LocationProvider,
    private val placeResolver: PlaceResolver,
    private val settings: SettingsStore,
) : ViewModel() {

    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state

    private var request: EditorRequest? = null

    fun load(request: EditorRequest) {
        if (this.request == request) return
        this.request = request
        viewModelScope.launch {
            val accounts = repository.accounts.first()
            val categories = repository.categories.first()
            val existing = request.txId?.let { repository.getTransaction(it) }
            val usable = accounts.filter { !it.archived }
            val trips = repository.trips.first()
            val autoLocation = settings.settings.first().locationEnabled && location.hasPermission()
            _state.value = if (existing != null) {
                EditorState(
                    loaded = true,
                    editing = existing,
                    type = existing.type,
                    digits = existing.amountCents.toString(),
                    accountId = existing.accountId,
                    toAccountId = existing.toAccountId,
                    categoryId = existing.categoryId,
                    channel = existing.channel,
                    merchant = existing.merchant.orEmpty(),
                    note = existing.note.orEmpty(),
                    date = Dates.toDate(existing.occurredAt),
                    accounts = accounts.filter { !it.archived || it.id == existing.accountId || it.id == existing.toAccountId },
                    categories = categories,
                    point = existing.point,
                    placeName = existing.placeId?.let { id -> repository.places.first().firstOrNull { it.id == id }?.name },
                    trips = trips,
                    tripExcluded = existing.tripExcluded,
                )
            } else {
                EditorState(
                    loaded = true,
                    type = request.type,
                    digits = request.amountCents?.takeIf { it > 0 }?.toString().orEmpty(),
                    accountId = request.accountId
                        ?: usable.firstOrNull { it.type != AccountType.CREDIT_CARD && it.id != request.toAccountId }?.id
                        ?: usable.firstOrNull()?.id,
                    toAccountId = request.toAccountId,
                    categoryId = request.categoryId,
                    merchant = request.merchant.orEmpty(),
                    accounts = usable,
                    categories = categories,
                    autoLocation = autoLocation,
                    trips = trips,
                )
            }
        }
    }

    fun setType(type: TxType) = _state.update {
        if (it.type == type) it else it.copy(type = type, categoryId = null, installments = 1)
    }

    fun setDigits(raw: String) = _state.update { it.copy(digits = raw.filter(Char::isDigit).trimStart('0').take(10)) }
    fun setAccount(id: Long) = _state.update { it.copy(accountId = id, installments = 1) }
    fun setToAccount(id: Long) = _state.update { it.copy(toAccountId = id) }
    fun setCategory(id: Long?) = _state.update { it.copy(categoryId = id) }
    fun setChannel(value: String) = _state.update { it.copy(channel = if (it.channel == value) null else value) }
    fun setMerchant(value: String) = _state.update { it.copy(merchant = value.take(60)) }
    fun setNote(value: String) = _state.update { it.copy(note = value.take(200)) }
    fun setDate(date: LocalDate) = _state.update { it.copy(date = date) }
    fun setPoint(point: GeoPoint?) = _state.update { it.copy(point = point, placeName = null, locationCleared = point == null) }
    fun setTripExcluded(excluded: Boolean) = _state.update { it.copy(tripExcluded = excluded) }

    fun useCurrentLocation() = viewModelScope.launch {
        _state.update { it.copy(locating = true) }
        val point = location.current()
        _state.update { if (point != null) it.copy(locating = false, point = point, placeName = null, locationCleared = false) else it.copy(locating = false) }
    }

    fun setInstallments(count: Int) = _state.update { it.copy(installments = count.coerceIn(1, 48)) }

    fun save(onDone: () -> Unit) {
        val s = _state.value
        val accountId = s.accountId ?: return
        if (!s.canSave || s.saving) return
        // Evita guardar dos veces si se toca de nuevo mientras llega la ubicación.
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            val merchant = s.merchant.trim().ifEmpty { null }
            val note = s.note.trim().ifEmpty { null }
            val isTransfer = s.type == TxType.TRANSFER
            val existing = s.editing
            // En uno nuevo de hoy, si no se eligió punto ni se quitó, se usa la ubicación actual.
            val where = s.point ?: if (existing == null && !s.locationCleared && s.date == LocalDate.now()) location.forMovement(timeoutMillis = 4_000) else null

            val txId: Long? = when {
                existing != null -> {
                    val keepsDay = Dates.toDate(existing.occurredAt) == s.date
                    repository.saveTransaction(
                        existing.copy(
                            amountCents = s.amountCents,
                            type = s.type,
                            occurredAt = if (keepsDay) existing.occurredAt else timestampFor(s.date),
                            accountId = accountId,
                            toAccountId = if (isTransfer) s.toAccountId else null,
                            categoryId = if (isTransfer) null else s.categoryId,
                            merchant = merchant,
                            note = note,
                            channel = s.channel,
                            status = TxStatus.CONFIRMED,
                            latitude = where?.latitude,
                            longitude = where?.longitude,
                            placeId = existing.placeId.takeIf { where == existing.point },
                            tripExcluded = s.tripExcluded,
                        ),
                    )
                }

                s.canUseInstallments && s.installments > 1 -> {
                    val description = merchant
                        ?: s.categories.firstOrNull { it.id == s.categoryId }?.name
                        ?: "Compra en cuotas"
                    repository.createInstallmentPurchase(accountId, s.categoryId, description, note, s.amountCents, s.installments, s.date, where)
                    null
                }

                else -> repository.saveTransaction(
                    TransactionEntity(
                        amountCents = s.amountCents,
                        type = s.type,
                        occurredAt = timestampFor(s.date),
                        accountId = accountId,
                        toAccountId = if (isTransfer) s.toAccountId else null,
                        categoryId = if (isTransfer) null else s.categoryId,
                        merchant = merchant,
                        note = note,
                        channel = s.channel,
                        source = TxSource.MANUAL,
                        rawNotificationId = request?.rawId,
                        latitude = where?.latitude,
                        longitude = where?.longitude,
                        tripExcluded = s.tripExcluded,
                    ),
                )
            }
            val rawId = request?.rawId
            if (rawId != null) {
                if (txId != null) capture.linkRaw(rawId, txId) else capture.ignoreRaw(rawId)
            }
            // Pone nombre a la zona y recalcula viajes cuando haya conexión.
            placeResolver.schedule()
            onDone()
        }
    }

    fun delete(onDone: () -> Unit) {
        val existing = _state.value.editing ?: return
        viewModelScope.launch {
            if (existing.status == TxStatus.PENDING) repository.discardCaptured(existing) else repository.deleteTransaction(existing.id)
            onDone()
        }
    }

    private fun timestampFor(date: LocalDate): Long =
        if (date == LocalDate.now()) System.currentTimeMillis() else Dates.noon(date)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransactionEditorSheet(request: EditorRequest, onDismiss: () -> Unit) {
    val viewModel: EditorViewModel = hiltViewModel(key = "editor-${request.nonce}")
    LaunchedEffect(request) { viewModel.load(request) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    val haptics = LocalHapticFeedback.current
    var showDatePicker by remember { mutableStateOf(false) }
    var showLocationOptions by remember { mutableStateOf(false) }
    var showMapPicker by remember { mutableStateOf(false) }

    AppSheet(onDismiss = onDismiss) { close ->
        if (!state.loaded) {
            Spacer(Modifier.height(320.dp))
            return@AppSheet
        }
        val editing = state.editing
        val pending = editing?.status == TxStatus.PENDING
        val types = listOf(TxType.EXPENSE, TxType.INCOME, TxType.TRANSFER)

        Segmented(
            options = listOf("Gasto", "Ingreso", "Transferencia"),
            selected = types.indexOf(state.type),
            onSelect = { viewModel.setType(types[it]) },
        )

        AmountInput(
            digits = state.digits,
            onDigits = viewModel::setDigits,
            color = when (state.type) {
                TxType.INCOME -> colors.positive
                TxType.EXPENSE -> colors.label
                TxType.TRANSFER -> colors.accent
            },
            autoFocus = editing == null && state.digits.isEmpty(),
        )

        if (state.type != TxType.TRANSFER) {
            FieldLabel("Categoría")
            CategoryPicker(state.visibleCategories, state.categoryId, viewModel::setCategory)
        }

        FieldLabel(if (state.type == TxType.TRANSFER) "Desde" else "Cuenta")
        AccountChips(state.accounts, state.accountId, viewModel::setAccount)

        if (state.type != TxType.TRANSFER) {
            FieldLabel(if (state.type == TxType.INCOME) "Por dónde entró" else "Por dónde salió")
            // Un medio detectado que no está en la lista (el nombre de un banco) también se muestra.
            val channels = (Channels.manual + listOfNotNull(state.channel)).distinct()
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                channels.forEach { channel -> Chip(channel, selected = channel == state.channel) { viewModel.setChannel(channel) } }
            }
        }

        if (state.type == TxType.TRANSFER) {
            FieldLabel("Hacia")
            AccountChips(state.accounts.filter { it.id != state.accountId }, state.toAccountId, viewModel::setToAccount)
        }

        Spacer(Modifier.height(Spacing.lg))
        if (state.type != TxType.TRANSFER) {
            AppTextField(
                value = state.merchant,
                onValueChange = viewModel::setMerchant,
                label = if (state.type == TxType.INCOME) "De quién (opcional)" else "Comercio o persona (opcional)",
            )
            Spacer(Modifier.height(Spacing.sm))
        }
        AppTextField(value = state.note, onValueChange = viewModel::setNote, label = "Nota (opcional)")

        Spacer(Modifier.height(Spacing.sm))
        GroupCard {
            ListRow(
                title = if (state.canUseInstallments && state.installments > 1) "Primera cuota" else "Fecha",
                trailing = { Text(Dates.dayLabel(state.date), style = Type.body, color = colors.accent) },
                divider = true,
                onClick = { showDatePicker = true },
            )
            ListRow(
                title = "Lugar",
                trailing = {
                    Text(
                        text = state.locationLabel,
                        style = Type.body,
                        color = if (state.point != null) colors.accent else colors.secondaryLabel,
                        maxLines = 1,
                    )
                },
                divider = state.canUseInstallments || state.trip != null,
                onClick = { showLocationOptions = true },
            )
            if (state.canUseInstallments) {
                ListRow(
                    title = "Cuotas",
                    subtitle = if (state.installments > 1 && state.amountCents > 0) {
                        "${state.installments} de ${Money.format(state.amountCents / state.installments)} aprox."
                    } else {
                        "Una sola cuota. Si es con intereses, escribe el total con intereses."
                    },
                    trailing = {
                        Stepper(
                            value = state.installments,
                            onChange = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.setInstallments(it)
                            },
                        )
                    },
                    divider = state.trip != null,
                )
            }
            state.trip?.let { trip ->
                ToggleRow(
                    title = "Contar en el viaje",
                    subtitle = trip.name,
                    checked = !state.tripExcluded,
                    onCheckedChange = { viewModel.setTripExcluded(!it) },
                )
            }
        }

        Spacer(Modifier.height(Spacing.xl))
        PrimaryButton(
            text = when {
                state.saving -> "Guardando…"
                pending -> "Confirmar"
                editing != null -> "Guardar cambios"
                else -> "Guardar"
            },
            enabled = state.canSave && !state.saving,
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                viewModel.save(close)
            },
        )
        if (editing != null) {
            Spacer(Modifier.height(Spacing.xs))
            TextAction(
                text = if (pending) "Descartar" else "Eliminar movimiento",
                color = colors.negative,
                onClick = { viewModel.delete(close) },
            )
        }
    }

    if (showDatePicker) {
        DatePickerSheet(initial = state.date, onPick = viewModel::setDate, onDismiss = { showDatePicker = false })
    }
    if (showLocationOptions) {
        AlertDialog(
            onDismissRequest = { showLocationOptions = false },
            title = { Text("Lugar del movimiento") },
            text = {
                Column {
                    TextAction("Usar donde estoy ahora") {
                        showLocationOptions = false
                        viewModel.useCurrentLocation()
                    }
                    TextAction("Elegir en el mapa") {
                        showLocationOptions = false
                        showMapPicker = true
                    }
                    if (state.point != null || state.locationLabel == "Se tomará al guardar") {
                        TextAction("Sin ubicación", color = colors.negative) {
                            showLocationOptions = false
                            viewModel.setPoint(null)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showLocationOptions = false }) { Text("Cancelar") } },
        )
    }
    if (showMapPicker) {
        MapPointPicker(initial = state.point, onPick = { viewModel.setPoint(it) }, onDismiss = { showMapPicker = false })
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = Type.footnote,
        color = Ui.colors.secondaryLabel,
        modifier = Modifier.padding(top = Spacing.lg, bottom = Spacing.sm, start = Spacing.xs),
    )
}

@Composable
private fun AccountChips(accounts: List<AccountEntity>, selectedId: Long?, onSelect: (Long) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        accounts.forEach { account ->
            val selected = account.id == selectedId
            Chip(
                label = account.name,
                selected = selected,
                leading = {
                    Icon(
                        AppIcons.account(account.type),
                        contentDescription = null,
                        tint = if (selected) Ui.colors.onAccent else Color(account.color),
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = { onSelect(account.id) },
            )
        }
    }
}

/**
 * Monto grande que se llena como en un POS: cada dígito entra por la derecha y los dos últimos
 * son los céntimos. El campo real es invisible; lo que se ve es el monto ya formateado.
 */
@Composable
private fun AmountInput(digits: String, onDigits: (String) -> Unit, color: Color, autoFocus: Boolean) {
    val focusRequester = remember { FocusRequester() }
    val cents = digits.toLongOrNull() ?: 0L
    val formatted = Money.format(cents)

    BasicTextField(
        value = digits,
        onValueChange = onDigits,
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .semantics { contentDescription = "Monto: $formatted" },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        singleLine = true,
        cursorBrush = SolidColor(Color.Transparent),
        textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
        decorationBox = { innerField ->
            Box(Modifier.fillMaxWidth().padding(vertical = Spacing.xl), contentAlignment = Alignment.Center) {
                Text(formatted, style = Type.moneyHero, color = if (cents == 0L) Ui.colors.tertiaryLabel else color)
                Box(Modifier.size(1.dp).alpha(0f)) { innerField() }
            }
        },
    )

    if (autoFocus) {
        LaunchedEffect(Unit) {
            // Espera a que la hoja termine de subir antes de pedir el teclado.
            delay(350)
            runCatching { focusRequester.requestFocus() }
        }
    }
}

@Composable
private fun Stepper(value: Int, onChange: (Int) -> Unit) {
    val colors = Ui.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepperButton(Icons.Rounded.Remove, "Menos cuotas", enabled = value > 1) { onChange(value - 1) }
        Text(
            text = value.toString(),
            style = Type.money,
            color = colors.label,
            modifier = Modifier.padding(horizontal = Spacing.md),
        )
        StepperButton(Icons.Rounded.Add, "Más cuotas", enabled = value < 48) { onChange(value + 1) }
    }
}

@Composable
private fun StepperButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .alpha(if (enabled) 1f else 0.35f)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = Ui.colors.accent, modifier = Modifier.size(22.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatePickerSheet(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    // El selector de Material trabaja con medianoche UTC, no con la zona local.
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                pickerState.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                onDismiss()
            }) { Text("Listo") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    ) {
        DatePicker(state = pickerState, showModeToggle = false)
    }
}
