package app.controlfinanciero.ui.feature.capture

import app.controlfinanciero.data.db.RawStatus
import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Rule
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.capture.CapturePermissions
import app.controlfinanciero.capture.CaptureRepository
import app.controlfinanciero.capture.InstalledApp
import app.controlfinanciero.capture.MovementParser
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.normalizedKey
import app.controlfinanciero.data.FinanceRepository
import app.controlfinanciero.data.SeedData
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.CaptureSourceEntity
import app.controlfinanciero.data.db.ParserRuleEntity
import app.controlfinanciero.data.db.RawNotificationEntity
import app.controlfinanciero.data.db.SourceKind
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.ui.designsystem.AppTextField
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
import app.controlfinanciero.ui.designsystem.ToggleRow
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.gutter
import app.controlfinanciero.ui.feature.catalog.ChoiceRow
import app.controlfinanciero.ui.feature.editor.EditorRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject

data class CaptureState(
    val sources: List<CaptureSourceEntity> = emptyList(),
    val rules: List<ParserRuleEntity> = emptyList(),
    val unrecognized: List<RawNotificationEntity> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(),
    val captureAlerts: Boolean = true,
    val ownerName: String = "",
) {
    val apps: List<CaptureSourceEntity> get() = sources.filter { it.kind == SourceKind.APP }
    val sms: CaptureSourceEntity? get() = sources.firstOrNull { it.key == SeedData.SMS_SOURCE_KEY }
    fun sourceLabel(key: String): String = sources.firstOrNull { it.key == key }?.label ?: key
}

@HiltViewModel
class CaptureViewModel @Inject constructor(
    private val capture: CaptureRepository,
    private val settings: SettingsStore,
    finance: FinanceRepository,
) : ViewModel() {

    val state: StateFlow<CaptureState> = combine(
        capture.sources,
        capture.rules,
        capture.unrecognized,
        finance.accounts,
        settings.settings,
    ) { sources, rules, unrecognized, accounts, settings ->
        CaptureState(sources, rules, unrecognized, accounts.filter { !it.archived }, settings.captureAlerts, settings.ownerName)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CaptureState())

    /** Últimos avisos leídos con su resultado, para el registro de "No reconocidas". */
    val recent: StateFlow<List<RawNotificationEntity>> = capture.recent
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _installedApps = MutableStateFlow<List<InstalledApp>?>(null)
    val installedApps: StateFlow<List<InstalledApp>?> = _installedApps

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    fun loadInstalledApps() = viewModelScope.launch { _installedApps.value = capture.installedApps() }

    fun addApp(app: InstalledApp) = viewModelScope.launch { capture.saveSource(capture.newAppSource(app)) }
    fun saveSource(source: CaptureSourceEntity, moveExisting: Boolean = false) = viewModelScope.launch {
        capture.saveSource(source)
        val accountId = source.accountId
        if (moveExisting && accountId != null) capture.moveToLinkedAccount(source, accountId)
    }

    suspend fun countElsewhere(source: CaptureSourceEntity, accountId: Long): Int = capture.countElsewhere(source, accountId)
    fun removeSource(key: String) = viewModelScope.launch { capture.removeSource(key) }

    fun setSmsEnabled(enabled: Boolean) = viewModelScope.launch {
        val current = state.value.sms ?: CaptureSourceEntity(SeedData.SMS_SOURCE_KEY, "SMS del banco", SourceKind.SMS)
        capture.saveSource(current.copy(enabled = enabled))
    }

    fun setCaptureAlerts(enabled: Boolean) = viewModelScope.launch { settings.setCaptureAlerts(enabled) }
    fun setOwnerName(name: String) = viewModelScope.launch { settings.setOwnerName(name) }

    fun saveRule(rule: ParserRuleEntity) = viewModelScope.launch {
        capture.saveRule(rule)
        reprocess(silentWhenNone = true)
    }

    fun deleteRule(id: Long) = viewModelScope.launch { capture.deleteRule(id) }
    fun ignore(raw: RawNotificationEntity) = viewModelScope.launch { capture.ignoreRaw(raw.id) }

    fun reprocess(silentWhenNone: Boolean = false) = viewModelScope.launch {
        val created = capture.reprocessUnrecognized()
        _message.value = when {
            created == 1 -> "1 aviso se convirtió en un movimiento por revisar."
            created > 1 -> "$created avisos se convirtieron en movimientos por revisar."
            silentWhenNone -> null
            else -> "Ningún aviso pendiente coincide con las reglas actuales."
        }
    }

    fun clearMessage() { _message.value = null }
}

@Composable
fun CaptureScreen(
    onBack: () -> Unit,
    onOpenUnrecognized: () -> Unit,
    onOpenRules: () -> Unit,
    viewModel: CaptureViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    val context = LocalContext.current

    var accessGranted by remember { mutableStateOf(CapturePermissions.notificationAccessGranted(context)) }
    var smsGranted by remember { mutableStateOf(CapturePermissions.smsGranted(context)) }
    LifecycleResumeEffect(Unit) {
        accessGranted = CapturePermissions.notificationAccessGranted(context)
        smsGranted = CapturePermissions.smsGranted(context)
        onPauseOrDispose { }
    }

    val smsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        smsGranted = granted
        viewModel.setSmsEnabled(granted)
    }
    val alertPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.setCaptureAlerts(granted)
    }

    var pickingApp by remember { mutableStateOf(false) }
    var editingName by remember { mutableStateOf(false) }
    var editingSource by remember { mutableStateOf<CaptureSourceEntity?>(null) }

    ScreenScaffold(
        title = "Captura automática",
        onBack = onBack,
        help = "La app lee los avisos de Yape, Plin y tus bancos, y los SMS de consumo, para anotar el movimiento por ti. Todo llega a \"Por revisar\" antes de contar.\n\n" +
            "La publicidad con montos se ignora. Si un pago no apareció, en \"No reconocidas\" está el registro de avisos leídos y qué pasó con cada uno.\n\n" +
            "Nada de esto sale de tu celular.",
    ) {
        item(key = "access") {
            GroupCard(Modifier.gutter()) {
                ListRow(
                    title = "Acceso a notificaciones",
                    subtitle = if (accessGranted) "Activado" else "Desactivado. Toca para permitirlo en los ajustes del sistema.",
                    leading = { IconBadge(Icons.Rounded.Notifications, if (accessGranted) colors.positive else colors.warning) },
                    showChevron = true,
                    divider = true,
                    onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                )
                ToggleRow(
                    title = "SMS del banco",
                    subtitle = "Lee las alertas de consumo que llegan por mensaje de texto.",
                    leading = { IconBadge(Icons.Rounded.Sms, colors.accent) },
                    checked = smsGranted && state.sms?.enabled == true,
                    onCheckedChange = { enable ->
                        if (enable && !smsGranted) smsPermission.launch(Manifest.permission.RECEIVE_SMS) else viewModel.setSmsEnabled(enable)
                    },
                    divider = true,
                )
                ToggleRow(
                    title = "Avisarme al detectar",
                    subtitle = "Una notificación discreta cada vez que se registra un movimiento.",
                    leading = { IconBadge(Icons.Rounded.Visibility, colors.accent) },
                    checked = state.captureAlerts,
                    onCheckedChange = { enable ->
                        if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            alertPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.setCaptureAlerts(enable)
                        }
                    },
                    divider = true,
                )
                ListRow(
                    title = "Permitir actividad en segundo plano",
                    subtitle = "Busca esta app en la lista y elige \"Sin restricciones\" para que el sistema no detenga la captura.",
                    leading = { IconBadge(Icons.Rounded.BatteryChargingFull, colors.accent) },
                    showChevron = true,
                    onClick = { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) },
                )
            }
            Footnote(
                "Si el sistema no te deja activar el acceso a notificaciones, abre la información de la app en Ajustes, " +
                    "toca el menú de tres puntos y elige \"Permitir ajustes restringidos\". Android lo exige para apps instaladas por APK.",
            )
        }

        item(key = "owner") {
            GroupCard(Modifier.gutter().padding(top = Spacing.md)) {
                ListRow(
                    title = "Tu nombre",
                    subtitle = state.ownerName.ifBlank { "Sin definir. Toca para escribirlo." },
                    leading = { IconBadge(Icons.Rounded.Visibility, colors.secondaryLabel) },
                    showChevron = true,
                    onClick = { editingName = true },
                )
            }
            Footnote("Como figura en tus bancos. Cuando un aviso dice que tú mismo te transferiste o plineaste, se registra como movimiento entre tus cuentas y no como ingreso.")
        }

        item(key = "apps-header") { SectionHeader("Apps que se leen", action = "Agregar", onAction = { pickingApp = true }) }
        item(key = "apps") {
            GroupCard(Modifier.gutter()) {
                if (state.apps.isEmpty()) {
                    Text("Agrega Yape, tu banco u otra app de pagos.", style = Type.subhead, color = colors.secondaryLabel, modifier = Modifier.padding(Spacing.lg))
                }
                state.apps.forEachIndexed { index, source ->
                    val account = state.accounts.firstOrNull { it.id == source.accountId }
                    ListRow(
                        title = source.label,
                        subtitle = buildString {
                            append(if (source.enabled) "Activa" else "En pausa")
                            append(" · ")
                            append(account?.name ?: "Cuenta por defecto")
                        },
                        leading = { IconBadge(Icons.Rounded.Apps, if (source.enabled) colors.accent else colors.tertiaryLabel) },
                        showChevron = true,
                        divider = index < state.apps.lastIndex,
                        onClick = { editingSource = source },
                    )
                }
            }
            Footnote("Solo se guardan los avisos de estas apps que mencionan un monto en soles. Nada sale de tu celular.")
        }

        item(key = "more-header") { SectionHeader("Lectura de avisos") }
        item(key = "more") {
            GroupCard(Modifier.gutter()) {
                ListRow(
                    title = "No reconocidas",
                    subtitle = when (val count = state.unrecognized.size) {
                        0 -> "Ningún aviso pendiente"
                        1 -> "1 aviso que ninguna regla entendió"
                        else -> "$count avisos que ninguna regla entendió"
                    },
                    leading = { IconBadge(Icons.Rounded.Visibility, colors.warning) },
                    showChevron = true,
                    divider = true,
                    onClick = onOpenUnrecognized,
                )
                ListRow(
                    title = "Reglas de lectura",
                    subtitle = "${state.rules.count { it.enabled }} activas",
                    leading = { IconBadge(Icons.Rounded.Rule, colors.accent) },
                    showChevron = true,
                    onClick = onOpenRules,
                )
            }
        }
    }

    if (pickingApp) {
        AppPickerSheet(
            viewModel = viewModel,
            alreadyAdded = state.apps.map { it.key }.toSet(),
            onDismiss = { pickingApp = false },
        )
    }

    if (editingName) {
        var name by remember { mutableStateOf(state.ownerName) }
        AppSheet(onDismiss = { editingName = false }, title = "Tu nombre") { close ->
            AppTextField(name, { name = it.take(60) }, "Nombres y apellidos")
            Footnote("Se guarda solo en este celular.")
            Spacer(Modifier.height(Spacing.xl))
            PrimaryButton("Guardar") {
                viewModel.setOwnerName(name)
                close()
            }
        }
    }

    editingSource?.let { source ->
        AppSheet(onDismiss = { editingSource = null }, title = source.label) { close ->
            var enabled by remember { mutableStateOf(source.enabled) }
            var accountId by remember { mutableStateOf(source.accountId) }
            GroupCard {
                ToggleRow("Leer sus notificaciones", checked = enabled, onCheckedChange = { enabled = it })
            }
            Text(
                text = "Registrar sus movimientos en",
                style = Type.footnote,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(top = Spacing.lg, bottom = Spacing.sm, start = Spacing.xs),
            )
            ChoiceRow(
                options = listOf<Long?>(null) + state.accounts.map { it.id },
                selected = accountId,
                label = { id -> state.accounts.firstOrNull { it.id == id }?.name ?: "Cuenta por defecto" },
                onSelect = { accountId = it },
            )
            // Lo que esta app ya capturó y quedó en otra cuenta se puede pasar a la elegida.
            var elsewhere by remember { mutableStateOf(0) }
            var move by remember { mutableStateOf(true) }
            LaunchedEffect(accountId) {
                elsewhere = accountId?.let { viewModel.countElsewhere(source, it) } ?: 0
            }
            if (elsewhere > 0) {
                GroupCard(Modifier.padding(top = Spacing.md)) {
                    ToggleRow(
                        title = if (elsewhere == 1) "Mover también 1 movimiento anterior" else "Mover también $elsewhere movimientos anteriores",
                        checked = move,
                        onCheckedChange = { move = it },
                    )
                }
                Footnote("Son los que ya llegaron por ${source.label} y están en otra cuenta. Los saldos se recalculan.")
            }
            Footnote(source.key, Modifier.padding(top = Spacing.sm))
            Spacer(Modifier.height(Spacing.xl))
            PrimaryButton("Guardar") {
                viewModel.saveSource(source.copy(enabled = enabled, accountId = accountId), moveExisting = move && elsewhere > 0)
                close()
            }
            TextAction("Dejar de leer esta app", color = colors.negative) {
                viewModel.removeSource(source.key)
                close()
            }
        }
    }
}

@Composable
private fun AppPickerSheet(viewModel: CaptureViewModel, alreadyAdded: Set<String>, onDismiss: () -> Unit) {
    val apps by viewModel.installedApps.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { viewModel.loadInstalledApps() }

    AppSheet(onDismiss = onDismiss, title = "Agregar app") { close ->
        AppTextField(query, { query = it }, "Buscar app instalada")
        Spacer(Modifier.height(Spacing.md))
        val needle = query.normalizedKey()
        val visible = apps.orEmpty()
            .filter { it.packageName !in alreadyAdded && (needle.isEmpty() || it.label.normalizedKey().contains(needle)) }
            .take(40)
        GroupCard {
            when {
                apps == null -> Text("Cargando apps…", style = Type.subhead, color = Ui.colors.secondaryLabel, modifier = Modifier.padding(Spacing.lg))
                visible.isEmpty() -> Text("No se encontró ninguna app.", style = Type.subhead, color = Ui.colors.secondaryLabel, modifier = Modifier.padding(Spacing.lg))
                else -> visible.forEachIndexed { index, app ->
                    ListRow(
                        title = app.label,
                        subtitle = app.packageName,
                        divider = index < visible.lastIndex,
                        onClick = {
                            viewModel.addApp(app)
                            close()
                        },
                    )
                }
            }
        }
    }
}

// Avisos que ninguna regla entendió

private val rawDateFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm", Dates.locale)

@Composable
fun UnrecognizedScreen(onBack: () -> Unit, onEdit: (EditorRequest) -> Unit, viewModel: CaptureViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var ruleDraft by remember { mutableStateOf<ParserRuleEntity?>(null) }
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    var showLog by remember { mutableStateOf(false) }

    ScreenScaffold(title = "No reconocidas", onBack = onBack) {
        if (state.unrecognized.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.CheckCircle,
                    title = "Nada pendiente",
                    message = "Aquí aparecen los avisos con un monto que ninguna regla supo interpretar.",
                )
            }
        }
        // Registro de todo lo leído: dice qué pasó con cada aviso (anotado, repetido, publicidad).
        val log = recent.filter { it.status != RawStatus.UNRECOGNIZED }
        if (log.isNotEmpty()) {
            item(key = "log-toggle") {
                GroupCard(Modifier.gutter().padding(bottom = Spacing.md)) {
                    ListRow(
                        title = "Avisos leídos",
                        subtitle = if (showLog) "Toca para ocultar" else "Los últimos ${log.size} y qué se hizo con cada uno. Si un pago no se anotó, aquí se ve por qué.",
                        subtitleLines = 3,
                        showChevron = !showLog,
                        onClick = { showLog = !showLog },
                    )
                }
            }
            if (showLog) {
                items(log, key = { "log-${it.id}" }) { raw ->
                    GroupCard(Modifier.gutter().padding(bottom = Spacing.sm)) {
                        Column(Modifier.padding(Spacing.lg)) {
                            Text(
                                text = "${state.sourceLabel(raw.sourceKey)} · ${rawDateFormat.format(Instant.ofEpochMilli(raw.postedAt).atZone(Dates.zone()))}",
                                style = Type.caption,
                                color = colors.secondaryLabel,
                            )
                            Text(raw.text, style = Type.footnote, color = colors.label, modifier = Modifier.padding(top = Spacing.xs))
                            Text(
                                text = when (raw.status) {
                                    RawStatus.PARSED -> if (raw.transactionId != null) "Se anotó como movimiento" else "Se leyó"
                                    RawStatus.DUPLICATE -> "Repetido: ya estaba anotado"
                                    RawStatus.IGNORED -> if (MovementParser.isPromo(raw.text)) "Publicidad: no es un movimiento" else "Descartado"
                                    RawStatus.UNRECOGNIZED -> "Sin reconocer"
                                },
                                style = Type.caption,
                                color = if (raw.status == RawStatus.PARSED) colors.positive else colors.secondaryLabel,
                                modifier = Modifier.padding(top = Spacing.xs),
                            )
                        }
                    }
                }
            }
        }
        if (state.unrecognized.isEmpty()) return@ScreenScaffold
        item(key = "intro") {
            Text(
                text = "Regístralos a mano o enséñale a la app: con una regla, los avisos como ese se leen solos desde ahora.",
                style = Type.subhead,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = Spacing.md),
            )
        }
        items(state.unrecognized, key = { it.id }) { raw ->
            val amount = MovementParser.extractAmount(raw.text)
            GroupCard(Modifier.gutter().padding(bottom = Spacing.md)) {
                Column(Modifier.padding(Spacing.lg)) {
                    Text(
                        text = "${state.sourceLabel(raw.sourceKey)} · ${rawDateFormat.format(Instant.ofEpochMilli(raw.postedAt).atZone(Dates.zone()))}",
                        style = Type.caption,
                        color = colors.secondaryLabel,
                    )
                    Text(raw.text, style = Type.callout, color = colors.label, modifier = Modifier.padding(top = Spacing.xs))
                }
                Row(Modifier.fillMaxWidth()) {
                    TextAction("Es gasto", Modifier.weight(1f)) {
                        onEdit(EditorRequest(type = TxType.EXPENSE, amountCents = amount, rawId = raw.id))
                    }
                    TextAction("Es ingreso", Modifier.weight(1f)) {
                        onEdit(EditorRequest(type = TxType.INCOME, amountCents = amount, rawId = raw.id))
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    TextAction("Enseñarle a la app", Modifier.weight(1f)) {
                        // La regla llega ya armada con las palabras fijas del aviso; solo se confirma.
                        val (keywords, direction) = MovementParser.suggestRule(raw.text)
                        ruleDraft = ParserRuleEntity(
                            name = state.sourceLabel(raw.sourceKey),
                            keywords = keywords,
                            direction = direction,
                            sourceKey = raw.sourceKey,
                            priority = 200,
                        )
                    }
                    TextAction("Ignorar", Modifier.weight(1f), color = colors.negative) { viewModel.ignore(raw) }
                }
            }
        }
    }

    ruleDraft?.let { draft ->
        RuleSheet(draft, onDismiss = { ruleDraft = null }, onSave = viewModel::saveRule, onDelete = {})
    }
    MessageDialog(viewModel)
}

// Reglas de lectura

@Composable
fun RulesScreen(onBack: () -> Unit, viewModel: CaptureViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = Ui.colors
    var editing by remember { mutableStateOf<ParserRuleEntity?>(null) }

    ScreenScaffold(
        title = "Reglas de lectura",
        onBack = onBack,
        actions = {
            IconButton(onClick = { editing = ParserRuleEntity(name = "", keywords = "", direction = TxType.EXPENSE, priority = 200) }) {
                Icon(Icons.Rounded.Add, contentDescription = "Agregar regla", tint = colors.accent)
            }
        },
    ) {
        item(key = "intro") {
            Text(
                text = "Cada regla dice: si el aviso contiene estas palabras, es un gasto o un ingreso. Se aplican de arriba hacia abajo y gana la primera que coincide.",
                style = Type.subhead,
                color = colors.secondaryLabel,
                modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = Spacing.md),
            )
        }
        item(key = "rules") {
            GroupCard(Modifier.gutter()) {
                state.rules.forEachIndexed { index, rule ->
                    ListRow(
                        title = rule.name.ifBlank { rule.keywords },
                        subtitle = buildString {
                            append(if (rule.direction == TxType.INCOME) "Ingreso" else "Gasto")
                            append(" · contiene \"${rule.keywords}\"")
                            if (!rule.enabled) append(" · en pausa")
                        },
                        showChevron = true,
                        divider = index < state.rules.lastIndex,
                        onClick = { editing = rule },
                    )
                }
            }
        }
        item(key = "reprocess") {
            TextAction("Volver a leer los avisos no reconocidos", Modifier.gutter().padding(top = Spacing.md)) { viewModel.reprocess() }
        }
    }

    editing?.let { rule ->
        RuleSheet(rule, onDismiss = { editing = null }, onSave = viewModel::saveRule, onDelete = viewModel::deleteRule)
    }
    MessageDialog(viewModel)
}

@Composable
private fun RuleSheet(initial: ParserRuleEntity, onDismiss: () -> Unit, onSave: (ParserRuleEntity) -> Unit, onDelete: (Long) -> Unit) {
    val isNew = initial.id == 0L
    var name by remember { mutableStateOf(initial.name) }
    var keywords by remember { mutableStateOf(initial.keywords) }
    var income by remember { mutableStateOf(initial.direction == TxType.INCOME) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var pattern by remember { mutableStateOf(initial.pattern.orEmpty()) }
    val patternValid = pattern.isBlank() || runCatching { Regex(pattern) }.isSuccess

    AppSheet(onDismiss = onDismiss, title = if (isNew) "Nueva regla" else "Editar regla") { close ->
        AppTextField(name, { name = it.take(40) }, "Nombre")
        Spacer(Modifier.height(Spacing.sm))
        AppTextField(keywords, { keywords = it.take(120) }, "Palabras que debe contener")
        Footnote("Separa varias con comas; deben aparecer todas. No importan tildes ni mayúsculas. Ejemplo: yapeaste")
        Spacer(Modifier.height(Spacing.md))
        Segmented(listOf("Es un gasto", "Es un ingreso"), if (income) 1 else 0) { income = it == 1 }
        Spacer(Modifier.height(Spacing.md))
        AppTextField(pattern, { pattern = it }, "Expresión regular (opcional)", singleLine = false)
        Footnote(
            if (patternValid) {
                "Avanzado: usa los grupos (?<amount>…) y (?<party>…) para extraer el monto y el comercio con precisión."
            } else {
                "La expresión regular no es válida."
            },
        )
        Spacer(Modifier.height(Spacing.md))
        GroupCard { ToggleRow("Regla activa", checked = enabled, onCheckedChange = { enabled = it }) }
        Spacer(Modifier.height(Spacing.xl))
        PrimaryButton("Guardar", enabled = keywords.isNotBlank() && patternValid) {
            onSave(
                initial.copy(
                    name = name.trim().ifEmpty { keywords.trim() },
                    keywords = keywords.trim(),
                    direction = if (income) TxType.INCOME else TxType.EXPENSE,
                    enabled = enabled,
                    pattern = pattern.trim().ifEmpty { null },
                ),
            )
            close()
        }
        if (!isNew) {
            TextAction("Eliminar regla", color = Ui.colors.negative) {
                onDelete(initial.id)
                close()
            }
        }
    }
}

@Composable
private fun MessageDialog(viewModel: CaptureViewModel) {
    val message by viewModel.message.collectAsStateWithLifecycle()
    message?.let {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = viewModel::clearMessage,
            text = { Text(it) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = viewModel::clearMessage) { Text("Entendido") } },
        )
    }
}
