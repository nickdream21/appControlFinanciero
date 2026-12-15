package app.controlfinanciero.ui.feature.places

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import app.controlfinanciero.ui.designsystem.Chip
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.AppSettings
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.data.db.TripEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.CategorySpend
import app.controlfinanciero.domain.GeoPoint
import app.controlfinanciero.domain.Ledger
import app.controlfinanciero.domain.PlaceSpend
import app.controlfinanciero.domain.TripSummary
import app.controlfinanciero.domain.Trips
import app.controlfinanciero.domain.TxRow
import app.controlfinanciero.domain.point
import app.controlfinanciero.location.LocationProvider
import app.controlfinanciero.location.PlaceResolver
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.ui.designsystem.AppTextField
import app.controlfinanciero.ui.designsystem.EmptyState
import app.controlfinanciero.ui.designsystem.Footnote
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.IconBadge
import app.controlfinanciero.ui.designsystem.ListRow
import app.controlfinanciero.ui.designsystem.MonthSwitcher
import app.controlfinanciero.ui.designsystem.PrimaryButton
import app.controlfinanciero.ui.designsystem.ProgressTrack
import app.controlfinanciero.ui.designsystem.ScreenScaffold
import app.controlfinanciero.ui.designsystem.SectionHeader
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.TextAction
import app.controlfinanciero.ui.designsystem.ToggleRow
import app.controlfinanciero.ui.designsystem.TxRowItem
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.gutter
import app.controlfinanciero.ui.feature.editor.DatePickerSheet
import app.controlfinanciero.ui.feature.editor.EditorRequest
import app.controlfinanciero.ui.feature.home.CategoryBar
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

private fun tripDates(trip: TripEntity): String {
    val start = LocalDate.ofEpochDay(trip.startEpochDay)
    val end = LocalDate.ofEpochDay(trip.endEpochDay)
    return if (start == end) Dates.short(start) else "${Dates.short(start)} – ${Dates.short(end)}"
}

// Dónde gastas

data class PlacesState(
    val loading: Boolean = true,
    val month: YearMonth = YearMonth.now(),
    val spends: List<PlaceSpend> = emptyList(),
    val locatedCents: Long = 0,
    val unlocatedCents: Long = 0,
    /** Movimientos con coordenadas que aún esperan conexión para saber el nombre de su zona. */
    val waitingForName: Int = 0,
    val rowsByPlace: Map<Long, List<TxRow>> = emptyMap(),
    val locationEnabled: Boolean = false,
    /** Categorías principales con gastos ubicados este mes, para filtrar. */
    val categories: List<app.controlfinanciero.data.db.CategoryEntity> = emptyList(),
    val categoryId: Long? = null,
    /** Burbujas del mapa, una por zona, del color de la categoría en que más se gastó ahí. */
    val bubbles: List<MapBubble> = emptyList(),
    /** Gastos del mes que no están en ninguna zona: sin coordenadas o sin nombre todavía. */
    val unlocated: List<TxRow> = emptyList(),
) {
    val canGoForward: Boolean get() = month < YearMonth.now()
}

@HiltViewModel
class PlacesViewModel @Inject constructor(private val repository: FinanceRepository, settings: SettingsStore) : ViewModel() {
    fun rename(placeId: Long, name: String) = viewModelScope.launch { repository.renamePlace(placeId, name) }

    private val month = MutableStateFlow(YearMonth.now())

    private val catalog = combine(repository.categories, repository.accounts, repository.places, settings.settings) { categories, accounts, places, settings ->
        Catalog(categories, accounts, places, settings)
    }

    private val category = MutableStateFlow<Long?>(null)

    fun selectCategory(id: Long?) { category.value = id }

    val state: StateFlow<PlacesState> = combine(repository.transactions, catalog, month, category) { txs, catalog, month, category ->
        val from = Dates.startOfDay(month.atDay(1))
        val to = Dates.startOfDay(month.plusMonths(1).atDay(1))
        val ofMonth = txs.filter {
            it.type == TxType.EXPENSE && it.status == TxStatus.CONFIRMED && it.occurredAt >= from && it.occurredAt < to
        }
        // Una subcategoría cuenta para su categoría principal.
        val parents = app.controlfinanciero.domain.CategoryTree.parents(catalog.categories)
        fun root(id: Long?) = id?.let { parents[it] ?: it }
        val present = ofMonth.filter { it.point != null }.mapNotNullTo(HashSet()) { root(it.categoryId) }
        val selected = category?.takeIf { it in present }
        val expenses = if (selected == null) ofMonth else ofMonth.filter { root(it.categoryId) == selected }
        val spends = Trips.byPlace(expenses, catalog.places)
        val located = spends.sumOf { it.cents }
        val colorOf = catalog.categories.associate { it.id to it.color }
        val max = spends.maxOfOrNull { it.cents } ?: 1L
        val byPlace = expenses.filter { it.placeId != null }.groupBy { it.placeId!! }
        PlacesState(
            loading = false,
            month = month,
            spends = spends,
            locatedCents = located,
            unlocatedCents = expenses.sumOf { it.amountCents } - located,
            waitingForName = expenses.count { it.point != null && it.placeId == null },
            rowsByPlace = Ledger.rows(expenses.filter { it.placeId != null }, catalog.categories, catalog.accounts)
                .groupBy { it.tx.placeId!! },
            locationEnabled = catalog.settings.locationEnabled,
            categories = catalog.categories.filter { it.id in present },
            categoryId = selected,
            bubbles = spends.map { spend ->
                val top = byPlace[spend.place.id].orEmpty().groupBy { root(it.categoryId) }
                    .maxByOrNull { (_, list) -> list.sumOf { it.amountCents } }?.key
                MapBubble(spend.center, "${spend.place.name}\n${Money.formatRounded(spend.cents)}", spend.cents.toFloat() / max, top?.let(colorOf::get))
            },
            unlocated = Ledger.rows(
                expenses.filter { tx -> tx.placeId == null || spends.none { it.place.id == tx.placeId } }.sortedByDescending { it.amountCents },
                catalog.categories,
                catalog.accounts,
            ),
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlacesState())

    fun previousMonth() { month.value = month.value.minusMonths(1) }
    fun nextMonth() { if (month.value < YearMonth.now()) month.value = month.value.plusMonths(1) }

    private data class Catalog(
        val categories: List<app.controlfinanciero.data.db.CategoryEntity>,
        val accounts: List<app.controlfinanciero.data.db.AccountEntity>,
        val places: List<app.controlfinanciero.data.db.PlaceEntity>,
        val settings: AppSettings,
    )
}

@Composable
fun PlacesScreen(
    onBack: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onEdit: (EditorRequest) -> Unit,
    viewModel: PlacesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var selected by remember { mutableStateOf<PlaceSpend?>(null) }
    var focus by remember { mutableStateOf<GeoPoint?>(null) }
    var recenter by remember { mutableStateOf(0) }
    var showUnlocated by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = "Dónde gastas",
        onBack = onBack,
        help = "Cada burbuja es una zona donde gastaste en el mes: su tamaño es el monto y su color, la categoría en que más se fue.\n\n" +
            "Toca una burbuja o una zona de la lista para ver sus gastos. Ahí mismo puedes ponerle tu propio nombre (Casa, Trabajo).\n\n" +
            "\"Fuera del mapa\" reúne los gastos sin lugar: ábrelos y marca dónde fueron.",
    ) {
        item(key = "month") {
            MonthSwitcher(state.month, state.canGoForward, viewModel::previousMonth, viewModel::nextMonth, Modifier.gutter())
        }

        if (state.categories.size > 1) {
            item(key = "categories") {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()).gutter().padding(top = Spacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Chip("Todo", selected = state.categoryId == null) { viewModel.selectCategory(null) }
                    state.categories.forEach { category ->
                        Chip(category.name, selected = state.categoryId == category.id) { viewModel.selectCategory(category.id) }
                    }
                }
            }
        }

        if (!state.loading && state.spends.isEmpty()) {
            item(key = "empty") {
                if (state.locationEnabled) {
                    EmptyState(
                        icon = Icons.Rounded.Place,
                        title = "Sin gastos con ubicación este mes",
                        message = if (state.waitingForName > 0) {
                            "Hay ${state.waitingForName} con coordenadas guardadas. Su zona aparecerá cuando el celular tenga conexión."
                        } else {
                            "Los gastos que registres desde ahora guardarán dónde los hiciste."
                        },
                    )
                } else {
                    EmptyState(
                        icon = Icons.Rounded.LocationOn,
                        title = "Activa la ubicación",
                        message = "Para ver en qué lugares gastas, la app necesita guardar dónde haces cada movimiento.",
                        actionLabel = "Configurar",
                        onAction = onOpenLocationSettings,
                    )
                }
            }
            return@ScreenScaffold
        }

        item(key = "map") {
            SpendMap(
                state.bubbles,
                Modifier.gutter().padding(top = Spacing.sm).fillMaxWidth().height(300.dp),
                focus = focus,
                recenter = recenter,
                onBubbleClick = { index -> state.spends.getOrNull(index)?.let { selected = it } },
            )
            if (state.spends.size > 1) {
                TextAction("Ver todas las zonas", color = colors.secondaryLabel) {
                    focus = null
                    recenter++
                }
            }
        }
        item(key = "list-header") { SectionHeader("Por zona") }
        item(key = "list") {
            GroupCard(Modifier.gutter()) {
                state.spends.forEachIndexed { index, spend ->
                    ListRow(
                        title = spend.place.name,
                        subtitle = listOfNotNull(
                            spend.place.city?.takeIf { it != spend.place.name },
                            if (spend.count == 1) "1 gasto" else "${spend.count} gastos",
                            "${(spend.fraction * 100).toInt()}%",
                        ).joinToString(" · "),
                        leading = { IconBadge(Icons.Rounded.Place, colors.accent) },
                        trailing = { Text(Money.format(spend.cents), style = Type.money, color = colors.label) },
                        showChevron = true,
                        divider = index < state.spends.lastIndex,
                        onClick = {
                            // Acerca el mapa a la zona y abre sus gastos.
                            focus = spend.center
                            selected = spend
                        },
                    )
                }
            }
            if (state.unlocated.isNotEmpty()) {
                GroupCard(Modifier.gutter().padding(top = Spacing.md)) {
                    ListRow(
                        title = "${Money.format(state.unlocatedCents)} fuera del mapa",
                        subtitle = (if (state.unlocated.size == 1) "1 gasto" else "${state.unlocated.size} gastos") +
                            " de este mes sin lugar. Toca para ponerles dónde fueron.",
                        leading = { IconBadge(Icons.Rounded.LocationOn, colors.secondaryLabel) },
                        showChevron = true,
                        onClick = { showUnlocated = true },
                    )
                }
            }
        }
    }

    if (showUnlocated) {
        AppSheet(onDismiss = { showUnlocated = false }, title = "Gastos sin lugar") { close ->
            Text(
                text = "Abre uno y toca \"Lugar\" para marcarlo en el mapa. Los que ya tienen el punto guardado reciben el nombre de su zona cuando hay conexión.",
                style = Type.subhead,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(bottom = Spacing.md),
            )
            GroupCard {
                state.unlocated.forEachIndexed { index, row ->
                    TxRowItem(row, divider = index < state.unlocated.lastIndex) {
                        close()
                        onEdit(EditorRequest(txId = row.tx.id))
                    }
                }
            }
        }
    }

    selected?.let { spend ->
        var renaming by remember(spend.place.id) { mutableStateOf(false) }
        var newName by remember(spend.place.id) { mutableStateOf(spend.place.name) }
        AppSheet(onDismiss = { selected = null }, title = spend.place.name) { close ->
            val rows = state.rowsByPlace[spend.place.id].orEmpty()
            val last = rows.maxOfOrNull { it.tx.occurredAt }
            Text(
                text = "${Money.format(spend.cents)} en ${Dates.monthLabel(state.month).lowercase(Dates.locale)}",
                style = Type.headline,
                color = colors.label,
            )
            Text(
                text = listOfNotNull(
                    if (spend.count == 1) "1 gasto" else "${spend.count} gastos de ${Money.format(spend.cents / spend.count)} en promedio",
                    last?.let { "el último, ${Dates.dayLabel(Dates.toDate(it)).lowercase(Dates.locale)}" },
                ).joinToString(" · "),
                style = Type.subhead,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(top = Spacing.xs, bottom = Spacing.md),
            )
            // Los locales donde más se gastó dentro de la zona.
            val byMerchant = rows.filter { !it.tx.merchant.isNullOrBlank() }.groupBy { it.tx.merchant!!.trim() }
                .map { (name, list) -> Triple(name, list.size, list.sumOf { it.tx.amountCents }) }
                .sortedByDescending { it.third }.take(4)
            if (byMerchant.size > 1) {
                GroupCard(Modifier.padding(bottom = Spacing.md)) {
                    byMerchant.forEachIndexed { index, (name, times, cents) ->
                        ListRow(
                            title = name,
                            subtitle = if (times == 1) "1 vez" else "$times veces",
                            trailing = { Text(Money.format(cents), style = Type.moneySmall, color = colors.label) },
                            divider = index < byMerchant.lastIndex,
                        )
                    }
                }
            }
            GroupCard {
                rows.forEachIndexed { index, row ->
                    TxRowItem(row, divider = index < rows.lastIndex) {
                        close()
                        onEdit(EditorRequest(txId = row.tx.id))
                    }
                }
            }
            if (renaming) {
                Spacer(Modifier.height(Spacing.md))
                AppTextField(newName, { newName = it.take(40) }, "Nombre de la zona (por ejemplo: Casa, Trabajo)")
                TextAction("Guardar el nombre") {
                    if (newName.isNotBlank()) {
                        viewModel.rename(spend.place.id, newName)
                        close()
                    }
                }
            } else {
                TextAction("Cambiar el nombre de la zona") { renaming = true }
            }
        }
    }
}

// Viajes

data class TripDetail(
    val summary: TripSummary,
    val breakdown: List<CategorySpend>,
    val bubbles: List<MapBubble>,
    val rows: List<TxRow>,
    val atHome: List<Long> = emptyList(),
) {
    val trip: TripEntity get() = summary.trip
}

data class TripsState(
    val loading: Boolean = true,
    val trips: List<TripDetail> = emptyList(),
    val homeDefined: Boolean = false,
)

@HiltViewModel
class TripsViewModel @Inject constructor(
    private val repository: FinanceRepository,
    private val resolver: PlaceResolver,
    settings: SettingsStore,
) : ViewModel() {

    private val catalog = combine(repository.categories, repository.accounts, repository.places, settings.settings) { categories, accounts, places, settings ->
        Quad(categories, accounts, places, settings.home)
    }

    val state: StateFlow<TripsState> = combine(repository.trips, repository.transactions, catalog) { trips, txs, catalog ->
        val (categories, accounts, places, home) = catalog
        val categoriesById = categories.associateBy { it.id }
        val details = trips.map { trip ->
            val summary = Trips.summary(trip, txs)
            val byCategory = summary.rows.groupBy { it.categoryId }.mapValues { (_, items) -> items.sumOf { it.amountCents } }
            val spends = Trips.byPlace(summary.rows, places)
            val max = spends.maxOfOrNull { it.cents } ?: 1L
            TripDetail(
                summary = summary,
                breakdown = byCategory.entries.sortedByDescending { it.value }.map { (id, cents) ->
                    CategorySpend(id?.let(categoriesById::get), cents, if (summary.totalCents > 0) cents.toFloat() / summary.totalCents else 0f)
                },
                bubbles = spends.map { MapBubble(it.place.point, "${it.place.name}\n${Money.formatRounded(it.cents)}", it.cents.toFloat() / max) },
                rows = Ledger.rows(summary.rows, categories, accounts),
                // Gastos de esas fechas hechos cerca de casa (antes de salir o al volver).
                atHome = if (home == null) emptyList() else summary.rows.filter { tx -> tx.point?.let { it.distanceKmTo(home) <= Trips.AWAY_RADIUS_KM } == true }.map { it.id },
            )
        }
        TripsState(loading = false, trips = details, homeDefined = home != null)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TripsState())

    fun save(trip: TripEntity) = viewModelScope.launch { repository.saveTrip(trip) }

    fun exclude(ids: List<Long>) = viewModelScope.launch { repository.excludeFromTrip(ids) }

    fun dismiss(trip: TripEntity) = viewModelScope.launch {
        repository.dismissTrip(trip)
        resolver.syncTrips()
    }

    private data class Quad(
        val categories: List<app.controlfinanciero.data.db.CategoryEntity>,
        val accounts: List<app.controlfinanciero.data.db.AccountEntity>,
        val places: List<app.controlfinanciero.data.db.PlaceEntity>,
        val home: GeoPoint?,
    )
}

@Composable
fun TripsScreen(
    onBack: () -> Unit,
    onOpenTrip: (Long) -> Unit,
    onOpenLocationSettings: () -> Unit,
    viewModel: TripsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var creating by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = "Viajes",
        onBack = onBack,
        help = "Con tu ciudad base definida, los gastos hechos lejos de ella se agrupan solos en viajes.\n\n" +
            "Un viaje cuenta todos los gastos de sus fechas. Si alguno no corresponde, ábrelo y desactiva \"Contar en el viaje\", o usa \"Quitar gastos hechos cerca de casa\".\n\n" +
            "Si cambias el nombre o las fechas, el viaje ya no se recalcula solo.",
        actions = {
            IconButton(onClick = { creating = true }) {
                Icon(Icons.Rounded.Add, contentDescription = "Crear viaje", tint = colors.accent)
            }
        },
    ) {
        if (!state.loading && !state.homeDefined) {
            item(key = "home-hint") {
                GroupCard(Modifier.gutter().padding(bottom = Spacing.md)) {
                    ListRow(
                        title = "Define tu ciudad base",
                        subtitle = "Con ella la app detecta sola tus viajes: todo gasto a más de 60 km cuenta como viaje.",
                        leading = { IconBadge(Icons.Rounded.Home, colors.accent) },
                        showChevron = true,
                        onClick = onOpenLocationSettings,
                    )
                }
            }
        }
        if (!state.loading && state.trips.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.Flight,
                    title = "Aún no hay viajes",
                    message = "Aparecerán solos cuando gastes lejos de tu ciudad base. También puedes crear uno con el botón +.",
                )
            }
        } else {
            item(key = "trips") {
                GroupCard(Modifier.gutter()) {
                    state.trips.forEachIndexed { index, detail ->
                        ListRow(
                            title = detail.trip.name,
                            subtitle = "${tripDates(detail.trip)} · ${detail.summary.days} ${if (detail.summary.days == 1) "día" else "días"}",
                            leading = { IconBadge(Icons.Rounded.Flight, colors.accent) },
                            trailing = { Text(Money.format(detail.summary.totalCents), style = Type.money, color = colors.label) },
                            showChevron = true,
                            divider = index < state.trips.lastIndex,
                            onClick = { onOpenTrip(detail.trip.id) },
                        )
                    }
                }
            }
        }
    }

    if (creating) {
        val today = LocalDate.now().toEpochDay()
        TripSheet(
            initial = TripEntity(name = "", startEpochDay = today, endEpochDay = today),
            onDismiss = { creating = false },
            onSave = viewModel::save,
            onDelete = null,
        )
    }
}

@Composable
fun TripScreen(tripId: Long, onBack: () -> Unit, onEdit: (EditorRequest) -> Unit, viewModel: TripsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    val detail = state.trips.firstOrNull { it.trip.id == tripId }
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    ScreenScaffold(
        title = detail?.trip?.name ?: "Viaje",
        onBack = onBack,
        actions = {
            if (detail != null) {
                IconButton(onClick = { editing = true }) {
                    Icon(Icons.Rounded.Edit, contentDescription = "Editar viaje", tint = colors.accent)
                }
            }
        },
    ) {
        if (detail == null) return@ScreenScaffold
        val summary = detail.summary

        item(key = "total") {
            GroupCard(Modifier.gutter()) {
                Column(Modifier.padding(Spacing.xl)) {
                    Text("Gastaste en este viaje", style = Type.subhead, color = colors.secondaryLabel)
                    Text(Money.format(summary.totalCents), style = Type.moneyHero, color = colors.label, maxLines = 1)
                    Text(
                        text = "${tripDates(detail.trip)} · ${summary.days} ${if (summary.days == 1) "día" else "días"} · " +
                            "${Money.format(summary.perDayCents)} por día",
                        style = Type.footnote,
                        color = colors.secondaryLabel,
                    )
                }
            }
        }

        if (detail.bubbles.isNotEmpty()) {
            item(key = "map") {
                SpendMap(detail.bubbles, Modifier.gutter().padding(top = Spacing.md).fillMaxWidth().height(260.dp))
            }
        }

        if (detail.breakdown.isNotEmpty()) {
            item(key = "categories-header") { SectionHeader("En qué se fue") }
            item(key = "categories") {
                GroupCard(Modifier.gutter()) {
                    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
                        detail.breakdown.forEach { CategoryBar(it) }
                    }
                }
            }
        }

        item(key = "rows-header") { SectionHeader("Movimientos") }
        item(key = "rows") {
            GroupCard(Modifier.gutter()) {
                if (detail.rows.isEmpty()) {
                    Text("No hay gastos confirmados en estas fechas.", style = Type.subhead, color = colors.secondaryLabel, modifier = Modifier.padding(Spacing.lg))
                }
                detail.rows.forEachIndexed { index, row ->
                    TxRowItem(row, divider = index < detail.rows.lastIndex) { onEdit(EditorRequest(txId = row.tx.id)) }
                }
            }
            if (detail.atHome.isNotEmpty()) {
                TextAction(if (detail.atHome.size == 1) "Quitar 1 gasto hecho cerca de casa" else "Quitar ${detail.atHome.size} gastos hechos cerca de casa") {
                    viewModel.exclude(detail.atHome)
                }
            }
            Footnote("Cuentan todos los gastos de estas fechas. Para sacar uno, ábrelo y desactiva \"Contar en el viaje\".")
        }
    }

    if (editing && detail != null) {
        TripSheet(detail.trip, onDismiss = { editing = false }, onSave = viewModel::save, onDelete = { confirmDelete = true })
    }
    if (confirmDelete && detail != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("¿Eliminar el viaje?") },
            text = { Text("Los movimientos no se borran; solo dejan de agruparse como \"${detail.trip.name}\".") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    viewModel.dismiss(detail.trip)
                    onBack()
                }) { Text("Eliminar", color = colors.negative) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun TripSheet(initial: TripEntity, onDismiss: () -> Unit, onSave: (TripEntity) -> Unit, onDelete: (() -> Unit)?) {
    val colors = Ui.colors
    var name by remember { mutableStateOf(initial.name) }
    var start by remember { mutableStateOf(LocalDate.ofEpochDay(initial.startEpochDay)) }
    var end by remember { mutableStateOf(LocalDate.ofEpochDay(initial.endEpochDay)) }
    var picking by remember { mutableStateOf<Boolean?>(null) } // true = inicio, false = fin

    AppSheet(onDismiss = onDismiss, title = if (initial.id == 0L) "Nuevo viaje" else "Editar viaje") { close ->
        AppTextField(name, { name = it.take(40) }, "Nombre del viaje")
        Spacer(Modifier.height(Spacing.md))
        GroupCard {
            ListRow("Desde", trailing = { Text(Dates.dayLabel(start), style = Type.body, color = colors.accent) }, divider = true, onClick = { picking = true })
            ListRow("Hasta", trailing = { Text(Dates.dayLabel(end), style = Type.body, color = colors.accent) }, onClick = { picking = false })
        }
        if (end.isBefore(start)) Footnote("La fecha final no puede ser anterior a la inicial.")
        Spacer(Modifier.height(Spacing.xl))
        PrimaryButton("Guardar", enabled = name.isNotBlank() && !end.isBefore(start)) {
            onSave(initial.copy(name = name.trim(), startEpochDay = start.toEpochDay(), endEpochDay = end.toEpochDay()))
            close()
        }
        if (onDelete != null) {
            TextAction("Eliminar viaje", color = colors.negative) {
                close()
                onDelete()
            }
        }
    }

    picking?.let { isStart ->
        DatePickerSheet(
            initial = if (isStart) start else end,
            onPick = { if (isStart) start = it else end = it },
            onDismiss = { picking = null },
        )
    }
}

// Ajustes de ubicación

@HiltViewModel
class LocationSettingsViewModel @Inject constructor(
    private val store: SettingsStore,
    private val location: LocationProvider,
    private val resolver: PlaceResolver,
) : ViewModel() {
    val settings: StateFlow<AppSettings> = store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    fun hasPermission() = location.hasPermission()
    fun hasBackgroundPermission() = location.hasBackgroundPermission()
    fun clearMessage() { _message.value = null }

    fun setEnabled(enabled: Boolean) = viewModelScope.launch {
        store.setLocationEnabled(enabled)
        if (enabled) resolver.schedule()
    }

    fun useCurrentAsHome() = viewModelScope.launch {
        _busy.value = true
        val point = location.current()
        _busy.value = false
        if (point == null) {
            _message.value = "No se pudo obtener tu ubicación. Revisa que el GPS esté encendido y el permiso concedido, o elígela en el mapa."
        } else {
            setHome(point)
        }
    }

    fun setHome(point: GeoPoint) = viewModelScope.launch {
        // El nombre es un adorno: sin conexión se guarda igual, solo con coordenadas.
        val name = runCatching { location.nameOf(point) }.getOrNull()
        store.setHome(point, name?.city ?: name?.name)
        resolver.syncTrips()
        resolver.schedule()
    }
}

@Composable
fun LocationSettingsScreen(onBack: () -> Unit, viewModel: LocationSettingsViewModel = hiltViewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val colors = Ui.colors

    var granted by remember { mutableStateOf(viewModel.hasPermission()) }
    var background by remember { mutableStateOf(viewModel.hasBackgroundPermission()) }
    var pickingHome by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        granted = viewModel.hasPermission()
        background = viewModel.hasBackgroundPermission()
        onPauseOrDispose { }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        granted = result.values.any { it }
        viewModel.setEnabled(granted)
    }
    val backgroundPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { background = it }
    val foregroundPermissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    ScreenScaffold(title = "Ubicación", onBack = onBack) {
        item(key = "main") {
            GroupCard(Modifier.gutter()) {
                ToggleRow(
                    title = "Guardar dónde gasto",
                    subtitle = "Adjunta la ubicación a cada movimiento nuevo.",
                    leading = { IconBadge(Icons.Rounded.LocationOn, colors.accent) },
                    checked = settings.locationEnabled && granted,
                    onCheckedChange = { enable ->
                        if (enable && !granted) permission.launch(foregroundPermissions) else viewModel.setEnabled(enable)
                    },
                    divider = true,
                )
                ListRow(
                    title = "Permiso de ubicación",
                    subtitle = if (granted) "Concedido" else "Falta. Toca para concederlo.",
                    leading = { IconBadge(Icons.Rounded.MyLocation, if (granted) colors.positive else colors.warning) },
                    divider = true,
                    onClick = if (granted) null else ({ permission.launch(foregroundPermissions) }),
                )
                ListRow(
                    title = "Con la app cerrada",
                    subtitle = when {
                        background -> "Permitido todo el tiempo"
                        !granted -> "Primero concede el permiso de ubicación."
                        else -> "Toca y elige \"Permitir todo el tiempo\" para ubicar también los yapeos y consumos detectados solos."
                    },
                    leading = { IconBadge(Icons.Rounded.Place, if (background) colors.positive else colors.warning) },
                    onClick = if (background || !granted || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        null
                    } else {
                        { backgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
                    },
                )
            }
            Footnote(
                "Las coordenadas se guardan cifradas en tu celular. Para saber el nombre del lugar se consultan al servicio de " +
                    "mapas de Android, sin montos ni otros datos. El mapa se descarga de OpenStreetMap.",
            )
        }

        item(key = "home-header") { SectionHeader("Ciudad base") }
        item(key = "home") {
            GroupCard(Modifier.gutter()) {
                ListRow(
                    title = settings.homeName ?: if (settings.home != null) "Definida" else "Sin definir",
                    subtitle = settings.home?.let { "%.4f, %.4f".format(it.latitude, it.longitude) }
                        ?: "Los gastos a más de 60 km de aquí se agrupan como viajes.",
                    leading = { IconBadge(Icons.Rounded.Home, if (settings.home != null) colors.positive else colors.secondaryLabel) },
                )
            }
            Row(Modifier.gutter().padding(top = Spacing.sm), horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                TextAction(if (busy) "Buscando…" else "Usar donde estoy", Modifier.weight(1f)) { if (!busy) viewModel.useCurrentAsHome() }
                TextAction("Elegir en el mapa", Modifier.weight(1f)) { pickingHome = true }
            }
        }
    }

    if (pickingHome) {
        MapPointPicker(initial = settings.home, onPick = viewModel::setHome, onDismiss = { pickingHome = false })
    }
    message?.let {
        AlertDialog(
            onDismissRequest = viewModel::clearMessage,
            text = { Text(it) },
            confirmButton = { TextButton(onClick = viewModel::clearMessage) { Text("Entendido") } },
        )
    }
}
