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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimeInput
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
import app.controlfinanciero.domain.People
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TripEntity
import app.controlfinanciero.domain.Bills
import app.controlfinanciero.domain.Ledger
import app.controlfinanciero.domain.CategoryTree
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
import app.controlfinanciero.ui.designsystem.Footnote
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
import java.time.LocalTime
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
    /** Gasto que se reparte entre varias personas (1: solo del usuario). */
    val splitAmong: Int = 1,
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
    /** El punto se tomó solo al abrir el formulario: deja de valer si se cambia la fecha. */
    val pointIsAuto: Boolean = false,
    /** Entre cuántas personas se reparte el gasto; con 1 es todo del usuario. */
    val splitAmong: Int = 1,
    /** Personas que quedan debiendo una parte cada una; las partes sin nombre van a "Me deben". */
    val splitPeople: List<Long> = emptyList(),
    /** "Mi parte" escrita a mano (puede ser 0: todo lo deben otros). Vacío: partes iguales. */
    val ownShareText: String = "",
    /** Cuota que cobra el banco en una compra en cuotas, si se sabe (con intereses). */
    val installmentText: String = "",
    /** Lo que otros ya deben de este gasto, anotado al repartirlo. */
    val linked: List<TransactionEntity> = emptyList(),
    /** La categoría la propuso la app por el comercio escrito: otra letra puede cambiarla. */
    val categoryIsSuggested: Boolean = false,
    /** Punto cercano para abrir el mapa cuando el movimiento no tiene lugar. */
    val nearby: GeoPoint? = null,
    val autoLocation: Boolean = false,
    val locating: Boolean = false,
    val saving: Boolean = false,
    /** El usuario cambió algo: cerrar sin guardar pregunta antes. */
    val edited: Boolean = false,
    /** Hora elegida a mano; null usa la del movimiento que se edita o la de ahora. */
    val time: LocalTime? = null,
    /** La ubicación tomada sola ya no vale: el gasto fue horas antes o en otro día. */
    val staleLocation: Boolean = false,
    /** Consumo ya captado por el total de la compra en cuotas que se está por guardar. */
    val duplicateCharge: TransactionEntity? = null,
    /** Aviso por revisar con el mismo monto y día que lo que se está guardando a mano. */
    val pendingTwin: TransactionEntity? = null,
    val trips: List<TripEntity> = emptyList(),
    val tripExcluded: Boolean = false,
) {
    val trip: TripEntity? get() = if (type == TxType.EXPENSE) Trips.tripOn(date.toEpochDay(), trips) else null
    val locationLabel: String
        get() = when {
            locating -> "Buscando…"
            placeName != null -> placeName
            point != null -> "Ubicación guardada"
            staleLocation -> "Fue en otro lugar · elegir"
            editing == null && autoLocation && !locationCleared && date == LocalDate.now() -> "Se tomará al guardar"
            else -> "Sin ubicación"
        }
    val amountCents: Long get() = digits.toLongOrNull() ?: 0L
    val people: List<AccountEntity> get() = accounts.filter { it.type == AccountType.PERSON }
    val canSplit: Boolean
        get() = type == TxType.EXPENSE && account?.type != AccountType.PERSON && linked.isEmpty() && editing?.installmentPlanId == null
    /** Parte del usuario cuando el gasto se reparte: la escrita a mano o, si no, una parte igual. */
    val shareCents: Long
        get() = when {
            !canSplit || splitAmong <= 1 -> amountCents
            else -> Money.parse(ownShareText)?.coerceIn(0, amountCents) ?: Bills.share(amountCents, splitAmong)
        }
    val installmentCents: Long? get() = Money.parse(installmentText)?.takeIf { it > 0 && installments > 1 }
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
            // El "Efectivo" que nunca se usó no ocupa lugar entre las cuentas, salvo que se pida.
            val unused = Ledger.unusedCash(accounts, repository.transactions.first()) - setOfNotNull(request.accountId, request.toAccountId)
            val usable = accounts.filter { !it.archived && it.id !in unused }
            val trips = repository.trips.first()
            val autoLocation = settings.settings.first().locationEnabled && location.hasPermission()
            // Para abrir el mapa cerca: el último movimiento con lugar o, si no hay, la ciudad base.
            val nearby = repository.transactions.first().firstOrNull { it.point != null }?.point ?: settings.settings.first().home
            // Un cobro capturado que corresponde a un pago fijo compartido se abre ya repartido.
            val sharedBill = existing?.takeIf { it.status == TxStatus.PENDING && it.type == TxType.EXPENSE }?.let { tx ->
                val parents = CategoryTree.parents(categories)
                repository.bills.first().firstOrNull { it.sharedAmong > 1 && Bills.matches(it, tx, parents) }
            }
            _state.value = if (existing != null) {
                EditorState(
                    loaded = true,
                    nearby = nearby,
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
                    splitAmong = sharedBill?.sharedAmong ?: 1,
                    linked = repository.linkedTo(existing.id),
                )
            } else {
                EditorState(
                    loaded = true,
                    nearby = nearby,
                    type = request.type,
                    digits = request.amountCents?.takeIf { it > 0 }?.toString().orEmpty(),
                    accountId = request.accountId
                        // La cuenta del último movimiento anotado a mano del mismo tipo: casi siempre es la misma.
                        ?: repository.transactions.first()
                            .filter { it.source == TxSource.MANUAL && it.type == request.type && it.type != TxType.TRANSFER }
                            .maxByOrNull { it.createdAt }?.accountId
                            ?.takeIf { id -> id != request.toAccountId && usable.any { it.id == id && it.type != AccountType.PERSON } }
                        ?: usable.firstOrNull { it.type.holdsMoney && it.id != request.toAccountId }?.id
                        ?: usable.firstOrNull()?.id,
                    toAccountId = request.toAccountId,
                    categoryId = request.categoryId,
                    merchant = request.merchant.orEmpty(),
                    accounts = usable,
                    categories = categories,
                    autoLocation = autoLocation,
                    trips = trips,
                    splitAmong = request.splitAmong.coerceIn(1, 20),
                )
            }
            // En uno nuevo se busca dónde está el usuario apenas se abre, para que vea el lugar antes de guardar.
            if (existing == null && autoLocation) locate(auto = true)
        }
    }

    private fun edit(change: (EditorState) -> EditorState) = _state.update { change(it).copy(edited = true) }

    fun setType(type: TxType) = edit {
        if (it.type == type) it else it.copy(type = type, categoryId = null, installments = 1)
    }

    fun setDigits(raw: String) = edit { it.copy(digits = raw.filter(Char::isDigit).trimStart('0').take(10)) }
    fun setAccount(id: Long) = edit { it.copy(accountId = id, installments = 1) }
    fun setToAccount(id: Long) = edit { it.copy(toAccountId = id) }
    fun setCategory(id: Long?) = edit { it.copy(categoryId = id, categoryIsSuggested = false) }
    fun setChannel(value: String) = edit { it.copy(channel = if (it.channel == value) null else value) }
    fun setMerchant(value: String) {
        edit { it.copy(merchant = value.take(60)) }
        // En uno nuevo sin categoría elegida a mano, se propone la que ya se usó con ese comercio.
        val before = _state.value
        if (before.editing != null || before.type == TxType.TRANSFER || (before.categoryId != null && !before.categoryIsSuggested)) return
        viewModelScope.launch {
            val learned = repository.learnedCategory(value) ?: return@launch
            _state.update { now ->
                val fits = now.visibleCategories.any { it.id == learned }
                if (now.merchant == value.take(60) && fits && (now.categoryId == null || now.categoryIsSuggested)) {
                    now.copy(categoryId = learned, categoryIsSuggested = true)
                } else {
                    now
                }
            }
        }
    }
    fun setNote(value: String) = edit { it.copy(note = value.take(200)) }
    fun setDate(date: LocalDate) = edit {
        // Lo que se tomó solo es de hoy: no sirve para un movimiento de otro día.
        if (it.pointIsAuto && date != LocalDate.now()) it.copy(date = date, point = null, placeName = null, pointIsAuto = false, staleLocation = true)
        else it.copy(date = date)
    }

    /** Un gasto de hace más de una hora no ocurrió donde está el usuario ahora. */
    fun setTime(time: LocalTime) = edit {
        val longAgo = it.date == LocalDate.now() && time.isBefore(LocalTime.now().minusHours(1))
        if (longAgo && it.editing == null && (it.pointIsAuto || (it.point == null && !it.locationCleared))) {
            it.copy(time = time, point = null, placeName = null, pointIsAuto = false, locationCleared = true, staleLocation = true)
        } else {
            it.copy(time = time)
        }
    }
    /** Para "Ir a mi ubicación" en el mapa; null sin permiso o sin señal. */
    suspend fun currentLocation(): GeoPoint? = if (location.hasPermission()) location.current(timeoutMillis = 6_000) else null

    fun setPoint(point: GeoPoint?) = edit { it.copy(point = point, placeName = null, locationCleared = point == null, pointIsAuto = false, staleLocation = false) }
    fun setSplit(among: Int) = edit {
        val count = among.coerceIn(1, 20)
        it.copy(splitAmong = count, splitPeople = it.splitPeople.take(count - 1))
    }

    /** Marca o desmarca a una persona; no se pueden elegir más que las otras partes del reparto. */
    fun toggleSplitPerson(id: Long) = edit {
        when {
            id in it.splitPeople -> it.copy(splitPeople = it.splitPeople - id)
            it.splitPeople.size < it.splitAmong - 1 -> it.copy(splitPeople = it.splitPeople + id)
            else -> it
        }
    }
    fun setOwnShare(text: String) = edit { it.copy(ownShareText = text.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(10)) }
    fun setInstallmentAmount(text: String) = edit { it.copy(installmentText = text.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(10)) }
    fun setTripExcluded(excluded: Boolean) = edit { it.copy(tripExcluded = excluded) }

    fun useCurrentLocation() = locate(auto = false)

    private fun locate(auto: Boolean) = viewModelScope.launch {
        _state.update { it.copy(locating = true) }
        val point = if (auto) location.forMovement(timeoutMillis = 6_000) else location.current()
        // El nombre necesita conexión; sin ella queda el punto y el nombre se pone después.
        val name = point?.let { found -> runCatching { location.nameOf(found) }.getOrNull() }
            ?.let { place -> listOfNotNull(place.name, place.city?.takeIf { it != place.name }).joinToString(", ") }
        _state.update {
            when {
                point == null -> it.copy(locating = false)
                // Mientras se buscaba, el usuario eligió otro punto, lo quitó o cambió el día.
                auto && (it.point != null || it.locationCleared || it.date != LocalDate.now()) -> it.copy(locating = false)
                else -> it.copy(locating = false, point = point, placeName = name, locationCleared = false, pointIsAuto = auto, staleLocation = false)
            }
        }
    }

    fun setInstallments(count: Int) = edit { it.copy(installments = count.coerceIn(1, 48)) }

    fun dismissDuplicate() = _state.update { it.copy(duplicateCharge = null) }

    fun dismissTwin() = _state.update { it.copy(pendingTwin = null) }

    /** El aviso por revisar era este mismo movimiento: se confirma ese con lo elegido aquí y no se crea otro. */
    fun confirmTwin(onDone: () -> Unit) {
        val s = _state.value
        val twin = s.pendingTwin ?: return
        _state.update { it.copy(pendingTwin = null, saving = true) }
        viewModelScope.launch {
            repository.saveTransaction(
                twin.copy(
                    status = TxStatus.CONFIRMED,
                    categoryId = if (twin.type == TxType.TRANSFER) null else s.categoryId ?: twin.categoryId,
                    note = s.note.trim().ifEmpty { twin.note },
                ),
            )
            onDone()
        }
    }

    /**
     * [replaceDuplicate] responde a la pregunta por un consumo ya captado con el total de la compra
     * en cuotas: true lo reemplaza por las cuotas, false guarda las dos, null aún no se preguntó.
     */
    fun save(onDone: () -> Unit, replaceDuplicate: Boolean? = null, keepTwin: Boolean = false) {
        val s = _state.value
        val accountId = s.accountId ?: return
        if (!s.canSave || s.saving) return
        // Evita guardar dos veces si se toca de nuevo mientras llega la ubicación.
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            val inInstallments = s.editing == null && s.canUseInstallments && s.installments > 1
            // Anotar a mano algo que ya llegó como aviso lo dejaría doble al confirmar el aviso.
            if (s.editing == null && request?.rawId == null && !inInstallments && !keepTwin) {
                val twin = repository.pendingTwin(s.type, s.amountCents, s.date)
                if (twin != null) {
                    _state.update { it.copy(saving = false, pendingTwin = twin) }
                    return@launch
                }
            }
            if (keepTwin) _state.update { it.copy(pendingTwin = null) }
            if (inInstallments && replaceDuplicate == null) {
                val captured = repository.capturedChargeFor(accountId, s.amountCents, s.date)
                if (captured != null) {
                    _state.update { it.copy(saving = false, duplicateCharge = captured) }
                    return@launch
                }
            }
            val replaces = s.duplicateCharge.takeIf { replaceDuplicate == true }
            val merchant = s.merchant.trim().ifEmpty { null }
            val note = s.note.trim().ifEmpty { null }
            val isTransfer = s.type == TxType.TRANSFER
            val existing = s.editing
            // En uno nuevo de hoy, si no se eligió punto ni se quitó, se usa la ubicación actual.
            val split = s.canSplit && s.splitAmong > 1 && s.amountCents > s.shareCents
            val amount = if (split) s.shareCents else s.amountCents
            val what = merchant ?: s.categories.firstOrNull { it.id == s.categoryId }?.name ?: "gasto compartido"
            // Una parte a cada persona elegida; lo que quede sin nombre va junto a "Me deben".
            val owed = mutableListOf<Pair<Long, Long>>()
            if (split) {
                val parts = People.split(s.amountCents - amount, s.splitAmong - 1)
                val named = s.splitPeople.take(parts.size)
                named.forEachIndexed { index, personId -> owed += personId to parts[index] }
                val unnamed = parts.drop(named.size).sum()
                if (unnamed > 0) owed += repository.receivableAccountId() to unnamed
            }
            // Todo lo deben otros: no hay gasto propio, el movimiento principal es la primera deuda.
            val onlyOthers = split && amount == 0L && owed.isNotEmpty()
            val occurredAt = when {
                s.time != null -> s.date.atTime(s.time).atZone(Dates.zone()).toInstant().toEpochMilli()
                existing != null && Dates.toDate(existing.occurredAt) == s.date -> existing.occurredAt
                else -> timestampFor(s.date)
            }
            val where = s.point ?: if (existing == null && !s.locationCleared && s.date == LocalDate.now()) location.forMovement(timeoutMillis = 4_000) else null

            val txId: Long? = when {
                existing != null -> {
                    repository.saveTransaction(
                        existing.copy(
                            amountCents = if (onlyOthers) owed.first().second else amount,
                            type = if (onlyOthers) TxType.TRANSFER else s.type,
                            occurredAt = occurredAt,
                            accountId = accountId,
                            toAccountId = if (onlyOthers) owed.first().first else if (isTransfer) s.toAccountId else null,
                            categoryId = if (isTransfer || onlyOthers) null else s.categoryId,
                            merchant = if (onlyOthers) "Su parte: $what".take(60) else merchant,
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
                    // En cuotas la deuda es de una sola persona: su parte se le suma con cada cuota.
                    repository.createInstallmentPurchase(
                        accountId, s.categoryId, description, note, s.amountCents, s.installments, s.date, where, replaces,
                        installmentCents = s.installmentCents,
                        owedBy = if (split) owed.first().first else null,
                        owedCents = if (split) s.amountCents - amount else 0,
                    )
                    null
                }

                else -> repository.saveTransaction(
                    TransactionEntity(
                        amountCents = if (onlyOthers) owed.first().second else amount,
                        type = if (onlyOthers) TxType.TRANSFER else s.type,
                        occurredAt = occurredAt,
                        accountId = accountId,
                        toAccountId = if (onlyOthers) owed.first().first else if (isTransfer) s.toAccountId else null,
                        categoryId = if (isTransfer || onlyOthers) null else s.categoryId,
                        merchant = if (onlyOthers) "Su parte: $what".take(60) else merchant,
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
            if (split && txId != null) {
                // Lo que pusiste por los demás no es gasto tuyo: sale de la cuenta y queda como plata
                // que te deben, enlazada al gasto para que se borre con él.
                val general = owed.lastOrNull()?.first?.takeIf { it !in s.splitPeople }
                for ((personId, cents) in if (onlyOthers) owed.drop(1) else owed) {
                    repository.saveTransaction(
                        TransactionEntity(
                            amountCents = cents,
                            type = TxType.TRANSFER,
                            occurredAt = occurredAt,
                            accountId = accountId,
                            toAccountId = personId,
                            merchant = (if (personId == general) "Parte de los demás: $what" else "Su parte: $what").take(60),
                            source = TxSource.MANUAL,
                            groupId = txId,
                        ),
                    )
                }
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

    var showTimePicker by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    AppSheet(
        onDismiss = onDismiss,
        dirty = state.edited && !state.saving,
        footer = { close ->
            if (state.loaded) {
                PrimaryButton(
                    text = when {
                        state.saving -> "Guardando…"
                        state.editing?.status == TxStatus.PENDING -> "Confirmar"
                        state.editing != null -> "Guardar cambios"
                        else -> "Guardar"
                    },
                    enabled = state.canSave && !state.saving,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        viewModel.save(close)
                    },
                )
            }
        },
    ) { close ->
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

        // El lugar se busca al abrir; se muestra aquí arriba para verlo sin bajar hasta "Lugar".
        Row(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClickLabel = "Cambiar lugar") { showLocationOptions = true }
                .padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Place,
                contentDescription = null,
                tint = if (state.point != null) colors.accent else colors.secondaryLabel,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(Spacing.xs))
            Text(
                text = state.locationLabel,
                style = Type.footnote,
                color = if (state.point != null) colors.accent else colors.secondaryLabel,
                maxLines = 1,
            )
        }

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
            if (!(state.canUseInstallments && state.installments > 1)) {
                ListRow(
                    title = "Hora",
                    trailing = {
                        val shown = state.time ?: editing?.let { Instant.ofEpochMilli(it.occurredAt).atZone(Dates.zone()).toLocalTime() }
                        Text(
                            text = shown?.format(timeFormat) ?: if (state.date == LocalDate.now()) "Ahora" else "Mediodía",
                            style = Type.body,
                            color = colors.accent,
                        )
                    },
                    divider = true,
                    onClick = { showTimePicker = true },
                )
            }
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
                divider = state.canSplit || state.canUseInstallments || state.trip != null,
                onClick = { showLocationOptions = true },
            )
            if (state.canSplit) {
                val inInstallments = state.canUseInstallments && state.installments > 1
                ListRow(
                    title = "Compartido entre",
                    subtitle = when {
                        state.splitAmong <= 1 -> "Solo tú. Sube el número si lo pagas a medias o si la compra fue para otra persona."
                        state.amountCents <= 0 -> "Escribe el monto para ver cuánto le toca a cada uno."
                        state.shareCents == 0L -> "Todo lo deben otros: no cuenta como gasto tuyo, queda como plata que te deben."
                        else -> "Tu parte: ${Money.format(state.shareCents)}. Los otros ${Money.format(state.amountCents - state.shareCents)} quedan como plata que te deben."
                    },
                    subtitleLines = 3,
                    trailing = {
                        Stepper(value = state.splitAmong, max = 20, what = "personas", onChange = viewModel::setSplit)
                    },
                    divider = state.splitAmong > 1 || state.canUseInstallments || state.trip != null,
                )
                if (state.splitAmong > 1) {
                    Column(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)) {
                        AppTextField(
                            value = state.ownShareText,
                            onValueChange = viewModel::setOwnShare,
                            label = "Mi parte (vacío: partes iguales; 0 si todo es de otros)",
                            keyboardType = KeyboardType.Decimal,
                            prefix = "S/ ",
                        )
                        if (state.people.isNotEmpty()) {
                            val each = People.split(state.amountCents - state.shareCents, state.splitAmong - 1).firstOrNull() ?: 0L
                            Text(
                                text = if (inInstallments) "¿Quién lo debe? En cuotas su parte se le suma cada mes, con la cuota."
                                else "Con quiénes (${Money.format(each)} cada uno). Lo que no marques queda en \"Me deben\".",
                                style = Type.footnote,
                                color = colors.secondaryLabel,
                                modifier = Modifier.padding(top = Spacing.md, bottom = Spacing.sm),
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                                state.people.forEach { person ->
                                    Chip(person.name, selected = person.id in state.splitPeople) { viewModel.toggleSplitPerson(person.id) }
                                }
                            }
                        }
                    }
                }
            }
            if (state.linked.isNotEmpty()) {
                ListRow(
                    title = "Otros deben ${Money.format(state.linked.sumOf { it.amountCents })} de este gasto",
                    subtitle = state.linked.joinToString(" · ") { tx ->
                        "${state.accounts.firstOrNull { it.id == tx.toAccountId }?.name ?: "Alguien"} ${Money.format(tx.amountCents)}"
                    } + ". Si eliminas el gasto, también se borra esa deuda.",
                    subtitleLines = 3,
                    divider = state.canUseInstallments || state.trip != null,
                )
            }
            if (state.canUseInstallments) {
                ListRow(
                    title = "Cuotas",
                    subtitle = if (state.installments > 1 && state.amountCents > 0) {
                        "${state.installments} de ${Money.format(state.amountCents / state.installments)} aprox."
                    } else {
                        "Una sola cuota."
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
                    divider = state.installments > 1 || state.trip != null,
                )
                if (state.installments > 1) {
                    Column(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm)) {
                        AppTextField(
                            value = state.installmentText,
                            onValueChange = viewModel::setInstallmentAmount,
                            label = "Cuota que cobra el banco (si la sabes)",
                            keyboardType = KeyboardType.Decimal,
                            prefix = "S/ ",
                        )
                        Footnote("El monto de arriba es el precio de la compra. Con la cuota del banco, los intereses quedan dentro de cada cuota.")
                    }
                }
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

        state.pendingTwin?.let { twin ->
            AlertDialog(
                onDismissRequest = viewModel::dismissTwin,
                title = { Text("¿Es este mismo movimiento?") },
                text = {
                    Text(
                        "En \"Por revisar\" ya hay un aviso de ${Money.format(twin.amountCents)} del ${Dates.shortWithTime(twin.occurredAt)}" +
                            (twin.merchant?.let { " ($it)" }.orEmpty()) +
                            ". Si es el mismo, se confirma ese y no se anota dos veces.",
                    )
                },
                confirmButton = { TextButton(onClick = { viewModel.confirmTwin(close) }) { Text("Sí, es el mismo") } },
                dismissButton = { TextButton(onClick = { viewModel.save(close, keepTwin = true) }) { Text("No, son dos") } },
            )
        }

        state.duplicateCharge?.let { captured ->
            AlertDialog(
                onDismissRequest = viewModel::dismissDuplicate,
                title = { Text("¿Es esta misma compra?") },
                text = {
                    Text(
                        "Ya hay un consumo de ${Money.format(captured.amountCents)} captado el ${Dates.short(Dates.toDate(captured.occurredAt))}" +
                            (captured.merchant?.let { " en $it" }.orEmpty()) +
                            ". Si es la misma compra, las cuotas lo reemplazan para que no quede doble.",
                    )
                },
                confirmButton = { TextButton(onClick = { viewModel.save(close, replaceDuplicate = true) }) { Text("Sí, reemplazarlo") } },
                dismissButton = { TextButton(onClick = { viewModel.save(close, replaceDuplicate = false) }) { Text("No, son dos compras") } },
            )
        }
        if (editing != null) {
            Spacer(Modifier.height(Spacing.xs))
            TextAction(
                text = if (pending) "Descartar" else "Eliminar movimiento",
                color = colors.negative,
                onClick = { if (pending) viewModel.delete(close) else confirmDelete = true },
            )
        }
        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("¿Eliminar este movimiento?") },
                text = {
                    Text(
                        if (editing?.installmentPlanId != null) "Es una cuota de una compra en cuotas: se borra solo esta cuota. No se puede deshacer."
                        else "El saldo de la cuenta cambia como si nunca hubiera pasado. No se puede deshacer.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmDelete = false
                        viewModel.delete(close)
                    }) { Text("Eliminar", color = colors.negative) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
            )
        }
    }

    if (showTimePicker) {
        val start = state.time ?: state.editing?.let { Instant.ofEpochMilli(it.occurredAt).atZone(Dates.zone()).toLocalTime() } 
            // De otro día sin hora elegida se guarda a mediodía: el reloj abre ahí, no en la hora de ahora.
            ?: if (state.date == LocalDate.now()) LocalTime.now() else LocalTime.NOON
        TimePickerSheet(initial = start, onPick = viewModel::setTime, onDismiss = { showTimePicker = false })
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
        MapPointPicker(
            initial = state.point,
            fallback = state.nearby,
            myLocation = viewModel::currentLocation,
            onPick = { viewModel.setPoint(it) },
            onDismiss = { showMapPicker = false },
            // El nombre del local tocado pasa a ser el comercio, si aún no se escribió uno.
            onPickPlace = { name -> if (state.merchant.isBlank() && state.type != TxType.TRANSFER) viewModel.setMerchant(name) },
        )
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
fun Stepper(value: Int, max: Int = 48, what: String = "cuotas", onChange: (Int) -> Unit) {
    val colors = Ui.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepperButton(Icons.Rounded.Remove, "Menos $what", enabled = value > 1) { onChange(value - 1) }
        Text(
            text = value.toString(),
            style = Type.money,
            color = colors.label,
            modifier = Modifier.padding(horizontal = Spacing.md),
        )
        StepperButton(Icons.Rounded.Add, "Más $what", enabled = value < max) { onChange(value + 1) }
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

private val timeFormat = java.time.format.DateTimeFormatter.ofPattern("h:mm a", Dates.locale)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerSheet(initial: LocalTime, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val pickerState = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = false)
    // El reloj salta de cinco en cinco al tocar; con el teclado se escribe el minuto exacto.
    var typing by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onPick(LocalTime.of(pickerState.hour, pickerState.minute))
                onDismiss()
            }) { Text("Listo") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { typing = !typing }) { Text(if (typing) "Usar el reloj" else "Escribir la hora") }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
        text = { if (typing) TimeInput(state = pickerState) else TimePicker(state = pickerState) },
    )
}
