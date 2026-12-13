package app.controlfinanciero.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import app.controlfinanciero.BuildConfig
import app.controlfinanciero.notify.Notifier
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

sealed interface UpdateStatus {
    data object None : UpdateStatus
    data class Available(val info: UpdateInfo) : UpdateStatus
    data class Downloading(val info: UpdateInfo, val percent: Int) : UpdateStatus
    data class Failed(val info: UpdateInfo, val message: String) : UpdateStatus
}

/**
 * Busca versiones nuevas publicadas en GitHub y las instala. Lo único que sale del celular es la
 * consulta de "¿hay versión nueva?"; no se envía ningún dato del usuario.
 */
@Singleton
class Updater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val notifier: Notifier,
) {
    private val _status = MutableStateFlow<UpdateStatus>(UpdateStatus.None)
    val status: StateFlow<UpdateStatus> = _status

    private val mutex = Mutex()
    private val prefs get() = context.getSharedPreferences("actualizacion", Context.MODE_PRIVATE)

    /**
     * Consulta la última versión. Devuelve la publicada si es más nueva que la instalada, null si
     * no hay, y lanza si no se pudo consultar. Con [notify], avisa una sola vez por versión.
     */
    suspend fun check(notify: Boolean): UpdateInfo? = withContext(Dispatchers.IO) {
        val info = UpdateChecker.parse(get(UpdateChecker.LATEST_URL))
        if (info == null || !UpdateChecker.isNewer(info, BuildConfig.VERSION_CODE)) {
            if (_status.value !is UpdateStatus.Downloading) _status.value = UpdateStatus.None
            return@withContext null
        }
        if (_status.value !is UpdateStatus.Downloading) _status.value = UpdateStatus.Available(info)
        if (notify && prefs.getInt("avisada", 0) < info.versionCode) {
            prefs.edit().putInt("avisada", info.versionCode).apply()
            notifier.updateAvailable(info.versionName)
        }
        info
    }

    /** Descarga el APK, comprueba su huella y abre el instalador de Android. */
    suspend fun install(info: UpdateInfo) = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                _status.value = UpdateStatus.Downloading(info, 0)
                val dir = File(context.cacheDir, "actualizaciones").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val apk = File(dir, "control-financiero-${info.versionCode}.apk")
                val actual = download(info.apkUrl, apk) { percent -> _status.value = UpdateStatus.Downloading(info, percent) }
                if (!actual.equals(info.sha256, ignoreCase = true)) {
                    apk.delete()
                    _status.value = UpdateStatus.Failed(info, "La descarga no coincide con la versión publicada. No se instaló nada.")
                    return@withContext
                }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.actualizaciones", apk)
                context.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
                _status.value = UpdateStatus.Available(info)
            } catch (e: Exception) {
                _status.value = UpdateStatus.Failed(info, "No se pudo descargar. Revisa tu conexión e inténtalo otra vez.")
            }
        }
    }

    private fun open(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "ControlFinanciero-Android")
        }

    private fun get(url: String): String {
        val connection = open(url)
        try {
            if (connection.responseCode != 200) error("HTTP ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** Guarda [url] en [target] y devuelve su SHA-256 en hexadecimal. */
    private fun download(url: String, target: File, onProgress: (Int) -> Unit): String {
        val connection = open(url).apply { setRequestProperty("Accept", "application/octet-stream") }
        try {
            if (connection.responseCode != 200) error("HTTP ${connection.responseCode}")
            val total = connection.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            var shown = -1
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        done += read
                        val percent = if (total > 0) (done * 100 / total).toInt() else 0
                        if (percent != shown) {
                            shown = percent
                            onProgress(percent)
                        }
                    }
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        } finally {
            connection.disconnect()
        }
    }
}
