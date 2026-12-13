package app.controlfinanciero.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Versión publicada en GitHub, lista para descargar. */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    /** Qué cambió, tal como se escribió al publicar. */
    val notes: String,
    val apkUrl: String,
    /** Huella SHA-256 del APK, en hexadecimal y minúsculas. */
    val sha256: String,
)

/** Lectura de la última versión publicada. Lógica pura, para poder probarla. */
object UpdateChecker {
    const val REPOSITORY = "nickdream21/appControlFinanciero"
    const val LATEST_URL = "https://api.github.com/repos/$REPOSITORY/releases/latest"
    private const val DOWNLOAD_PREFIX = "https://github.com/$REPOSITORY/releases/download/"

    private val versionCodeLine = Regex("(?im)^versionCode:\\s*(\\d+)\\s*$")
    private val shaLine = Regex("(?im)^SHA-256:\\s*([0-9a-f]{64})\\s*$")

    /**
     * Interpreta la respuesta de GitHub. Devuelve null si le falta algo (número de versión, huella
     * o APK) o si el APK no está en este repositorio: sin esos datos no se ofrece actualizar.
     */
    fun parse(json: String): UpdateInfo? = runCatching {
        val release = Json.parseToJsonElement(json).jsonObject
        if (release["draft"]?.jsonPrimitive?.content == "true" || release["prerelease"]?.jsonPrimitive?.content == "true") return null
        val body = release["body"]?.jsonPrimitive?.content.orEmpty()
        val code = versionCodeLine.find(body)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val sha = shaLine.find(body)?.groupValues?.get(1)?.lowercase() ?: return null
        val apk = release["assets"]?.jsonArray
            ?.map { it.jsonObject }
            ?.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(".apk") == true }
            ?.get("browser_download_url")?.jsonPrimitive?.content
            ?.takeIf { it.startsWith(DOWNLOAD_PREFIX) }
            ?: return null
        val notes = body.lines()
            .filterNot { versionCodeLine.matches(it) || shaLine.matches(it) }
            .joinToString("\n").trim()
        UpdateInfo(code, release["tag_name"]?.jsonPrimitive?.content.orEmpty().removePrefix("v"), notes, apk, sha)
    }.getOrNull()

    fun isNewer(info: UpdateInfo, installedVersionCode: Int): Boolean = info.versionCode > installedVersionCode
}
