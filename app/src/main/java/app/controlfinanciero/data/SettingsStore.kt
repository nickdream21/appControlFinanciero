package app.controlfinanciero.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import app.controlfinanciero.domain.GeoPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "ajustes")

data class AppSettings(
    val biometricLock: Boolean = false,
    val paymentReminders: Boolean = true,
    val captureAlerts: Boolean = true,
    /** Guardar dónde se hace cada movimiento. Apagado hasta que el usuario lo activa. */
    val locationEnabled: Boolean = false,
    /** Ciudad base: lo que queda lejos de aquí cuenta como viaje. */
    val home: GeoPoint? = null,
    val homeName: String? = null,
    /** Copia cifrada diaria en [backupFolder] (una carpeta elegida por el usuario). */
    val autoBackup: Boolean = false,
    val backupFolder: String? = null,
    /** Además, dejar la copia cifrada donde Android la sube a la cuenta de Google. */
    val cloudBackup: Boolean = false,
    val lastBackupAt: Long = 0,
    /** Notificación del domingo con lo gastado en la semana. */
    val weeklySummary: Boolean = true,
    /** Recordatorio semanal para comparar los saldos con el banco. */
    val balanceReminder: Boolean = true,
    /** Nombre del usuario como figura en sus bancos, para reconocer movimientos entre sus cuentas. */
    val ownerName: String = "",
)

@Singleton
class SettingsStore @Inject constructor(@ApplicationContext private val context: Context) {

    val settings: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            biometricLock = prefs[BIOMETRIC] ?: false,
            paymentReminders = prefs[REMINDERS] ?: true,
            captureAlerts = prefs[CAPTURE_ALERTS] ?: true,
            locationEnabled = prefs[LOCATION] ?: false,
            home = prefs[HOME_LAT]?.let { lat -> prefs[HOME_LNG]?.let { lng -> GeoPoint(lat, lng) } },
            homeName = prefs[HOME_NAME],
            autoBackup = prefs[AUTO_BACKUP] ?: false,
            backupFolder = prefs[BACKUP_FOLDER],
            cloudBackup = prefs[CLOUD_BACKUP] ?: false,
            lastBackupAt = prefs[LAST_BACKUP] ?: 0,
            weeklySummary = prefs[WEEKLY] ?: true,
            balanceReminder = prefs[BALANCE_REMINDER] ?: true,
            ownerName = prefs[OWNER_NAME].orEmpty(),
        )
    }

    suspend fun setBiometricLock(enabled: Boolean) = context.dataStore.edit { it[BIOMETRIC] = enabled }
    suspend fun setPaymentReminders(enabled: Boolean) = context.dataStore.edit { it[REMINDERS] = enabled }
    suspend fun setCaptureAlerts(enabled: Boolean) = context.dataStore.edit { it[CAPTURE_ALERTS] = enabled }
    suspend fun setLocationEnabled(enabled: Boolean) = context.dataStore.edit { it[LOCATION] = enabled }

    suspend fun setHome(point: GeoPoint, name: String?) = context.dataStore.edit {
        it[HOME_LAT] = point.latitude
        it[HOME_LNG] = point.longitude
        if (name != null) it[HOME_NAME] = name else it.remove(HOME_NAME)
    }

    suspend fun setAutoBackup(folder: String?) = context.dataStore.edit {
        it[AUTO_BACKUP] = folder != null
        if (folder != null) it[BACKUP_FOLDER] = folder else it.remove(BACKUP_FOLDER)
        if (folder == null) it[CLOUD_BACKUP] = false
    }

    suspend fun setCloudBackup(enabled: Boolean) = context.dataStore.edit { it[CLOUD_BACKUP] = enabled }
    suspend fun setWeeklySummary(enabled: Boolean) = context.dataStore.edit { it[WEEKLY] = enabled }
    suspend fun setBalanceReminder(enabled: Boolean) = context.dataStore.edit { it[BALANCE_REMINDER] = enabled }
    suspend fun setOwnerName(name: String) = context.dataStore.edit { it[OWNER_NAME] = name.trim() }
    suspend fun setLastBackup(at: Long) = context.dataStore.edit { it[LAST_BACKUP] = at }

    private companion object {
        val AUTO_BACKUP = booleanPreferencesKey("auto_backup")
        val BACKUP_FOLDER = stringPreferencesKey("backup_folder")
        val CLOUD_BACKUP = booleanPreferencesKey("cloud_backup")
        val LAST_BACKUP = longPreferencesKey("last_backup_at")
        val WEEKLY = booleanPreferencesKey("weekly_summary")
        val BALANCE_REMINDER = booleanPreferencesKey("balance_reminder")
        val OWNER_NAME = stringPreferencesKey("owner_name")
        val BIOMETRIC = booleanPreferencesKey("biometric_lock")
        val REMINDERS = booleanPreferencesKey("payment_reminders")
        val CAPTURE_ALERTS = booleanPreferencesKey("capture_alerts")
        val LOCATION = booleanPreferencesKey("location_enabled")
        val HOME_LAT = doublePreferencesKey("home_lat")
        val HOME_LNG = doublePreferencesKey("home_lng")
        val HOME_NAME = stringPreferencesKey("home_name")
    }
}
