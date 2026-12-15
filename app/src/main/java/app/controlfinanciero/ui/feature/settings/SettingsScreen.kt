package app.controlfinanciero.ui.feature.settings

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.controlfinanciero.data.AppSettings
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.data.backup.BackupException
import app.controlfinanciero.data.backup.BackupManager
import app.controlfinanciero.data.backup.BackupVault
import app.controlfinanciero.data.backup.BackupWorker
import app.controlfinanciero.core.Dates
import android.content.Intent
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Autorenew
import java.time.temporal.ChronoUnit
import app.controlfinanciero.ui.designsystem.AppSheet
import app.controlfinanciero.ui.designsystem.Footnote
import app.controlfinanciero.ui.designsystem.GroupCard
import app.controlfinanciero.ui.designsystem.IconBadge
import app.controlfinanciero.ui.designsystem.ListRow
import app.controlfinanciero.ui.designsystem.PrimaryButton
import app.controlfinanciero.ui.designsystem.Radii
import app.controlfinanciero.ui.designsystem.ScreenScaffold
import androidx.compose.material.icons.rounded.SystemUpdate
import app.controlfinanciero.BuildConfig
import app.controlfinanciero.update.Updater
import app.controlfinanciero.ui.designsystem.SectionHeader
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.ToggleRow
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.designsystem.gutter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/** Desbloqueo con huella, rostro o el PIN/patrón del celular. */
object AppLock {
    private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    fun isAvailable(activity: FragmentActivity): Boolean =
        BiometricManager.from(activity).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    fun prompt(activity: FragmentActivity, onSuccess: () -> Unit) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Control Financiero")
            .setSubtitle("Confirma que eres tú para ver tus finanzas")
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback).authenticate(info)
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val store: SettingsStore,
    private val backup: BackupManager,
    private val vault: BackupVault,
    private val updater: Updater,
) : ViewModel() {

    /** Busca una versión nueva; si la hay, empieza a descargarla e instalarla. */
    fun checkUpdate() = viewModelScope.launch {
        val info = runCatching { updater.check(notify = false) }.getOrElse {
            _message.value = "No se pudo consultar. Revisa tu conexión."
            return@launch
        }
        if (info == null) {
            _message.value = "Ya tienes la última versión."
        } else {
            _message.value = "Descargando la versión ${info.versionName}…"
            updater.install(info)
        }
    }


    val settings: StateFlow<AppSettings> = store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    fun setBiometricLock(enabled: Boolean) = viewModelScope.launch { store.setBiometricLock(enabled) }
    fun setPaymentReminders(enabled: Boolean) = viewModelScope.launch { store.setPaymentReminders(enabled) }
    fun setWeeklySummary(enabled: Boolean) = viewModelScope.launch { store.setWeeklySummary(enabled) }
    fun setBalanceReminder(enabled: Boolean) = viewModelScope.launch { store.setBalanceReminder(enabled) }
    fun show(message: String) { _message.value = message }

    /** Activa la copia diaria: guarda la contraseña protegida por el celular y la carpeta elegida. */
    fun enableAutoBackup(password: String, folder: Uri, onReady: () -> Unit) = viewModelScope.launch {
        vault.save(password.toCharArray())
        store.setAutoBackup(folder.toString())
        onReady()
    }

    fun disableAutoBackup(onReady: () -> Unit) = viewModelScope.launch {
        store.setAutoBackup(null)
        vault.clear()
        onReady()
    }

    fun setCloudBackup(enabled: Boolean, onReady: () -> Unit) = viewModelScope.launch {
        store.setCloudBackup(enabled)
        onReady()
    }
    fun clearMessage() { _message.value = null }

    fun export(uri: Uri, password: String) = run("No se pudo crear el backup") {
        val count = backup.export(uri, password.toCharArray())
        "Backup creado con $count movimientos. Guarda bien la contraseña: sin ella no se puede restaurar."
    }

    /** Backup ya abierto que espera la confirmación, y cuántos movimientos hay hoy en la app. */
    private val _preview = MutableStateFlow<Pair<app.controlfinanciero.data.backup.BackupData, Int>?>(null)
    val preview: StateFlow<Pair<app.controlfinanciero.data.backup.BackupData, Int>?> = _preview

    /** Abre el backup y muestra qué trae; no cambia nada hasta [confirmImport]. */
    fun import(uri: Uri, password: String) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            try {
                _preview.value = backup.read(uri, password.toCharArray()) to backup.currentCount()
            } catch (e: BackupException) {
                _message.value = e.message
            } catch (e: Exception) {
                _message.value = "No se pudo abrir el backup. Revisa la contraseña y el archivo."
            } finally {
                _busy.value = false
            }
        }
    }

    fun cancelImport() { _preview.value = null }

    fun confirmImport() {
        val data = _preview.value?.first ?: return
        _preview.value = null
        run("No se pudo restaurar el backup") {
            val count = backup.apply(data)
            "Backup restaurado: $count movimientos."
        }
    }

    fun exportCsv(uri: Uri) = run("No se pudo exportar") {
        val count = backup.exportCsv(uri)
        "Se exportaron $count movimientos. El archivo CSV no está cifrado."
    }

    private fun run(failure: String, block: suspend () -> String) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _message.value = try {
                block()
            } catch (e: BackupException) {
                e.message
            } catch (e: Exception) {
                "$failure: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                _busy.value = false
            }
        }
    }
}

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenCategories: () -> Unit,
    onOpenBudgets: () -> Unit,
    onOpenBills: () -> Unit,
    onOpenCapture: () -> Unit,
    onOpenInbox: () -> Unit,
    onOpenLocation: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val preview by viewModel.preview.collectAsStateWithLifecycle()
    val colors = Ui.colors
    val activity = LocalContext.current as? FragmentActivity

    // El flujo de backup tiene dos pasos (contraseña y archivo); estos estados guardan el intermedio.
    var askExportPassword by remember { mutableStateOf(false) }
    var exportPassword by remember { mutableStateOf("") }
    var importUri by remember { mutableStateOf<Uri?>(null) }

    val createBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) viewModel.export(uri, exportPassword)
        exportPassword = ""
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> importUri = uri }
    val createCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) viewModel.exportCsv(uri)
    }
    val context = LocalContext.current
    var askAutoPassword by remember { mutableStateOf(false) }
    var autoPassword by remember { mutableStateOf("") }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            // Sin esto el permiso sobre la carpeta se pierde al reiniciar el celular.
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            viewModel.enableAutoBackup(autoPassword, uri) { BackupWorker.runNow(context) }
        }
        autoPassword = ""
    }
    val reminderPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        viewModel.setPaymentReminders(granted)
        if (!granted) viewModel.show("Sin permiso de notificaciones no se pueden mostrar recordatorios.")
    }

    ScreenScaffold(title = "Ajustes", onBack = onBack) {
        item(key = "data-header") { SectionHeader("Tus datos") }
        item(key = "data") {
            GroupCard(Modifier.gutter()) {
                ListRow("Cuentas y tarjetas", leading = { IconBadge(Icons.Rounded.AccountBalanceWallet, colors.accent) }, showChevron = true, divider = true, onClick = onOpenAccounts)
                ListRow("Categorías", leading = { IconBadge(Icons.Rounded.Category, Color(0xFFBF5AF2)) }, showChevron = true, divider = true, onClick = onOpenCategories)
                ListRow("Presupuestos", leading = { IconBadge(Icons.Rounded.PieChart, Color(0xFFFF9500)) }, showChevron = true, divider = true, onClick = onOpenBudgets)
                ListRow("Pagos fijos", subtitle = "Internet, celular, cuotas de cada mes", leading = { IconBadge(Icons.Rounded.Schedule, Color(0xFF34C759)) }, showChevron = true, onClick = onOpenBills)
            }
        }

        item(key = "capture-header") { SectionHeader("Captura automática") }
        item(key = "capture") {
            GroupCard(Modifier.gutter()) {
                ListRow("Fuentes y permisos", subtitle = "Yape, Plin, bancos y SMS", leading = { IconBadge(Icons.Rounded.NotificationsActive, colors.accent) }, showChevron = true, divider = true, onClick = onOpenCapture)
                ListRow("Movimientos por revisar", leading = { IconBadge(Icons.Rounded.Inbox, colors.warning) }, showChevron = true, divider = true, onClick = onOpenInbox)
                ListRow("Ubicación y viajes", subtitle = if (settings.locationEnabled) "Guardando dónde gastas" else "Desactivada", leading = { IconBadge(Icons.Rounded.Place, colors.accent) }, showChevron = true, onClick = onOpenLocation)
            }
        }

        item(key = "security-header") { SectionHeader("Seguridad y avisos") }
        item(key = "security") {
            GroupCard(Modifier.gutter()) {
                ToggleRow(
                    title = "Bloqueo al abrir",
                    subtitle = "Pide huella, rostro o el PIN del celular.",
                    leading = { IconBadge(Icons.Rounded.Fingerprint, colors.positive) },
                    checked = settings.biometricLock,
                    onCheckedChange = { enable ->
                        when {
                            !enable -> viewModel.setBiometricLock(false)
                            activity == null || !AppLock.isAvailable(activity) ->
                                viewModel.show("Primero configura un bloqueo de pantalla (PIN, patrón o huella) en tu celular.")
                            // Se verifica antes de activar, para no dejar la app bloqueada sin salida.
                            else -> AppLock.prompt(activity) { viewModel.setBiometricLock(true) }
                        }
                    },
                    divider = true,
                )
                ToggleRow(
                    title = "Recordar pagos",
                    subtitle = "Tarjeta y pagos fijos: 3 días antes, el día anterior y el día que vencen.",
                    leading = { IconBadge(Icons.Rounded.Schedule, colors.accent) },
                    checked = settings.paymentReminders,
                    onCheckedChange = { enable ->
                        if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            reminderPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.setPaymentReminders(enable)
                        }
                    },
                    divider = true,
                )
                ToggleRow(
                    title = "Resumen semanal",
                    subtitle = "Cada domingo: cuánto gastaste, en qué y cuánto te queda del presupuesto.",
                    leading = { IconBadge(Icons.Rounded.PieChart, colors.accent) },
                    checked = settings.weeklySummary,
                    onCheckedChange = viewModel::setWeeklySummary,
                    divider = true,
                )
                ToggleRow(
                    title = "Comparar saldos",
                    subtitle = "Cada sábado te recuerdo revisar que tus cuentas digan lo mismo que tu banco.",
                    leading = { IconBadge(Icons.Rounded.AccountBalanceWallet, colors.accent) },
                    checked = settings.balanceReminder,
                    onCheckedChange = viewModel::setBalanceReminder,
                )
            }
        }

        item(key = "backup-header") { SectionHeader("Respaldo") }
        item(key = "backup") {
            GroupCard(Modifier.gutter()) {
                ToggleRow(
                    title = "Respaldo automático diario",
                    subtitle = when {
                        !settings.autoBackup -> "Copia cifrada cada día en una carpeta de tu celular."
                        settings.lastBackupAt == 0L -> "Activado. Creando la primera copia…"
                        else -> "Última copia: ${agoText(settings.lastBackupAt)}. Se guardan las últimas ${BackupWorker.KEEP}."
                    },
                    leading = { IconBadge(Icons.Rounded.Autorenew, colors.positive) },
                    checked = settings.autoBackup,
                    onCheckedChange = { enable ->
                        if (enable) askAutoPassword = true else viewModel.disableAutoBackup { BackupWorker.runNow(context) }
                    },
                    divider = true,
                )
                if (settings.autoBackup) {
                    ToggleRow(
                        title = "Copia en tu cuenta de Google",
                        subtitle = "Android la sube cifrada con el respaldo del celular.",
                        leading = { IconBadge(Icons.Rounded.Cloud, colors.accent) },
                        checked = settings.cloudBackup,
                        onCheckedChange = { enable -> viewModel.setCloudBackup(enable) { BackupWorker.runNow(context) } },
                        divider = true,
                    )
                }
                if (settings.autoBackup) {
                    ListRow(
                        title = "Respaldar ahora",
                        subtitle = "Crea la copia de hoy sin esperar a la automática.",
                        leading = { IconBadge(Icons.Rounded.Autorenew, colors.accent) },
                        divider = true,
                        onClick = {
                            BackupWorker.runNow(context)
                            viewModel.show("Creando la copia. En unos segundos verás \"Última copia: hoy\" arriba.")
                        },
                    )
                }
                ListRow(
                    title = "Crear backup cifrado",
                    subtitle = "Un archivo protegido con contraseña. Guárdalo en Drive o donde prefieras.",
                    leading = { IconBadge(Icons.Rounded.Download, colors.accent) },
                    divider = true,
                    onClick = { if (!busy) askExportPassword = true },
                )
                ListRow(
                    title = "Restaurar backup",
                    subtitle = "Reemplaza todos los datos actuales por los del archivo.",
                    leading = { IconBadge(Icons.Rounded.Restore, colors.warning) },
                    divider = true,
                    onClick = { if (!busy) openBackup.launch(arrayOf("*/*")) },
                )
                ListRow(
                    title = "Exportar a CSV",
                    subtitle = "Para abrir en Excel o Google Sheets. Sin cifrar.",
                    leading = { IconBadge(Icons.Rounded.TableChart, colors.positive) },
                    onClick = { if (!busy) createCsv.launch("movimientos-${LocalDate.now()}.csv") },
                )
            }
            Footnote(
                "Tus datos viven solo en este celular, cifrados. Si lo pierdes o desinstalas la app sin un backup, no se pueden recuperar.",
            )
        }

        item(key = "about-header") { SectionHeader("Acerca de") }
        item(key = "about") {
            GroupCard(Modifier.gutter()) {
                ListRow(
                    title = "Versión ${BuildConfig.VERSION_NAME}",
                    subtitle = "Toca para buscar una actualización.",
                    leading = { IconBadge(Icons.Rounded.SystemUpdate, colors.positive) },
                    showChevron = true,
                    onClick = viewModel::checkUpdate,
                )
            }
            Footnote("Las actualizaciones se descargan del repositorio de la app y se comprueban antes de instalarse. No se envía ningún dato tuyo.")
        }
    }

    if (askAutoPassword) {
        PasswordSheet(
            title = "Contraseña del respaldo",
            confirm = true,
            action = "Elegir la carpeta",
            warning = null,
            onDismiss = { askAutoPassword = false },
            onSubmit = { password ->
                autoPassword = password
                pickFolder.launch(null)
            },
        )
    }

    if (askExportPassword) {
        PasswordSheet(
            title = "Contraseña del backup",
            confirm = true,
            action = "Elegir dónde guardarlo",
            onDismiss = { askExportPassword = false },
            onSubmit = { password ->
                exportPassword = password
                createBackup.launch("control-financiero-${LocalDate.now()}.cfbk")
            },
        )
    }

    importUri?.let { uri ->
        PasswordSheet(
            title = "Restaurar backup",
            confirm = false,
            action = "Ver qué trae",
            warning = "Primero verás qué contiene. Nada cambia hasta que lo confirmes.",
            onDismiss = { importUri = null },
            onSubmit = { password -> viewModel.import(uri, password) },
        )
    }

    preview?.let { (data, current) ->
        val newer = current - data.transactions.size
        AlertDialog(
            onDismissRequest = viewModel::cancelImport,
            title = { Text("¿Restaurar este backup?") },
            text = {
                Text(
                    "Es del ${Dates.shortWithTime(data.exportedAt)}: ${data.transactions.size} movimientos, " +
                        "${data.accounts.size} cuentas y ${data.categories.size} categorías.\n\n" +
                        "Ahora tienes $current movimientos" +
                        (if (newer > 0) ": perderías al menos $newer que anotaste después." else ".") +
                        " Todo lo actual se borra y se reemplaza.",
                )
            },
            confirmButton = { TextButton(onClick = viewModel::confirmImport) { Text("Reemplazar mis datos", color = Ui.colors.negative) } },
            dismissButton = { TextButton(onClick = viewModel::cancelImport) { Text("Cancelar") } },
        )
    }

    message?.let {
        AlertDialog(
            onDismissRequest = viewModel::clearMessage,
            text = { Text(it) },
            confirmButton = { TextButton(onClick = viewModel::clearMessage) { Text("Entendido") } },
        )
    }
}

private fun agoText(at: Long): String =
    when (val days = ChronoUnit.DAYS.between(Dates.toDate(at), LocalDate.now())) {
        0L -> "hoy"
        1L -> "ayer"
        else -> "hace $days días"
    }

@Composable
private fun PasswordSheet(
    title: String,
    confirm: Boolean,
    action: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
    warning: String? = null,
) {
    var password by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    val valid = password.length >= 6 && (!confirm || password == repeat)

    AppSheet(onDismiss = onDismiss, title = title) { close ->
        PasswordField(password, { password = it }, "Contraseña")
        if (confirm) {
            Spacer(Modifier.height(Spacing.sm))
            PasswordField(repeat, { repeat = it }, "Repite la contraseña")
            Footnote(
                when {
                    password.isNotEmpty() && password.length < 6 -> "Usa al menos 6 caracteres."
                    repeat.isNotEmpty() && password != repeat -> "Las contraseñas no coinciden."
                    else -> "Sin esta contraseña el backup no se puede abrir. No hay forma de recuperarla."
                },
            )
        }
        if (warning != null) Footnote(warning)
        Spacer(Modifier.height(Spacing.xl))
        PrimaryButton(action, enabled = valid, color = if (warning != null) Ui.colors.negative else Ui.colors.accent) {
            onSubmit(password)
            close()
        }
    }
}

@Composable
private fun PasswordField(value: String, onValueChange: (String) -> Unit, label: String) {
    val colors = Ui.colors
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(Radii.md),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surface,
            unfocusedContainerColor = colors.surface,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
    )
}
