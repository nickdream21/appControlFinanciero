package app.controlfinanciero.capture

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process

/** Por qué la captura automática no está funcionando, de lo más grave a lo menos. */
enum class CaptureProblem(val title: String, val detail: String) {
    DISCONNECTED(
        "La captura automática está detenida",
        "El celular desconectó el lector. Toca para revisar los permisos.",
    ),
    SENSITIVE_HIDDEN(
        "Algunos avisos llegan ocultos",
        "Android oculta los que traen códigos (Yape). Se arregla por cable.",
    ),
}

/**
 * Revisa si la captura sigue viva. Falla en silencio cuando el sistema desconecta el lector o,
 * tras reinstalar, quita el permiso para leer avisos con códigos; aquí se detecta para avisar.
 */
object CaptureHealth {

    /** Lo pone el lector al conectarse y al desconectarse. */
    @Volatile var listenerConnected: Boolean = false

    /** Null si todo está bien o si el usuario nunca activó la captura (eso se ofrece aparte). */
    fun problem(context: Context): CaptureProblem? = when {
        !CapturePermissions.notificationAccessGranted(context) -> null
        !listenerConnected -> CaptureProblem.DISCONNECTED
        sensitiveHidden(context) -> CaptureProblem.SENSITIVE_HIDDEN
        else -> null
    }

    private fun sensitiveHidden(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return false
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
        // Si el sistema no conoce el permiso (otra versión o fabricante), no hay nada que reportar.
        val mode = runCatching {
            appOps.unsafeCheckOpNoThrow("android:receive_sensitive_notifications", Process.myUid(), context.packageName)
        }.getOrNull() ?: return false
        return mode != AppOpsManager.MODE_ALLOWED
    }
}
