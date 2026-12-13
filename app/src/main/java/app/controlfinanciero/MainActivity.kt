package app.controlfinanciero

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.controlfinanciero.data.AppSettings
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.notify.Notifier
import app.controlfinanciero.ui.AppRoot
import app.controlfinanciero.ui.designsystem.AppTheme
import app.controlfinanciero.ui.designsystem.IconBadge
import app.controlfinanciero.ui.designsystem.PrimaryButton
import app.controlfinanciero.ui.designsystem.Spacing
import app.controlfinanciero.ui.designsystem.Type
import app.controlfinanciero.ui.designsystem.Ui
import app.controlfinanciero.ui.feature.settings.AppLock
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var settingsStore: SettingsStore

    private var unlocked by mutableStateOf(false)
    private var destination by mutableStateOf<String?>(null)
    private var backgroundedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        destination = intent?.getStringExtra(Notifier.EXTRA_DESTINATION)

        setContent {
            AppTheme {
                // null mientras se leen los ajustes: evita mostrar datos antes de saber si hay bloqueo.
                val settings by settingsStore.settings.collectAsStateWithLifecycle(initialValue = null as AppSettings?)
                val current = settings
                when {
                    current == null -> Box(Modifier.fillMaxSize().background(Ui.colors.background))
                    current.biometricLock && !unlocked -> LockScreen(onUnlock = ::requestUnlock)
                    else -> AppRoot(destination = destination, onDestinationHandled = { destination = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        destination = intent.getStringExtra(Notifier.EXTRA_DESTINATION)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) backgroundedAt = SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        // Vuelve a pedir desbloqueo si la app estuvo fuera de pantalla más de un momento.
        if (backgroundedAt != 0L && SystemClock.elapsedRealtime() - backgroundedAt > RELOCK_AFTER_MS) unlocked = false
        backgroundedAt = 0L
    }

    private fun requestUnlock() {
        if (AppLock.isAvailable(this)) {
            AppLock.prompt(this) { unlocked = true }
        } else {
            // El usuario quitó el bloqueo de pantalla del celular: no hay con qué verificar.
            unlocked = true
        }
    }

    private companion object {
        const val RELOCK_AFTER_MS = 30_000L
    }
}

@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    LaunchedEffect(Unit) { onUnlock() }
    Column(
        modifier = Modifier.fillMaxSize().background(Ui.colors.background).padding(Spacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        IconBadge(Icons.Rounded.Lock, Ui.colors.accent, size = 72.dp)
        Spacer(Modifier.height(Spacing.xl))
        Text("Control Financiero", style = Type.title, color = Ui.colors.label)
        Text("Tus finanzas están protegidas", style = Type.subhead, color = Ui.colors.secondaryLabel)
        Spacer(Modifier.height(Spacing.xxl))
        PrimaryButton("Desbloquear", Modifier.width(220.dp), onClick = onUnlock)
    }
}
