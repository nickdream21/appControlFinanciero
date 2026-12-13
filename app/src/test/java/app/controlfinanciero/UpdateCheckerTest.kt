package app.controlfinanciero

import app.controlfinanciero.update.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    private val sha = "a".repeat(64)
    private val url = "https://github.com/${UpdateChecker.REPOSITORY}/releases/download/v1.0.7/control-financiero.apk"

    private fun release(body: String, asset: String = url, extra: String = "") =
        """{"tag_name":"v1.0.7","draft":false,"prerelease":false,$extra"body":${quote(body)},"assets":[{"name":"control-financiero.apk","browser_download_url":"$asset"}]}"""

    private fun quote(text: String) = "\"" + text.replace("\n", "\\n") + "\""

    @Test
    fun `lee version huella y novedades`() {
        val info = UpdateChecker.parse(release("Mejoras en consejos\n- Corrige pestañas\n\nversionCode: 107\nSHA-256: $sha"))!!
        assertEquals(107, info.versionCode)
        assertEquals("1.0.7", info.versionName)
        assertEquals(sha, info.sha256)
        assertEquals("Mejoras en consejos\n- Corrige pestañas", info.notes)
        assertEquals(url, info.apkUrl)
    }

    @Test
    fun `sin huella o sin numero de version no se ofrece`() {
        assertNull(UpdateChecker.parse(release("versionCode: 107")))
        assertNull(UpdateChecker.parse(release("SHA-256: $sha")))
    }

    @Test
    fun `un apk alojado fuera del repositorio se rechaza`() {
        assertNull(UpdateChecker.parse(release("versionCode: 107\nSHA-256: $sha", asset = "https://example.com/control-financiero.apk")))
    }

    @Test
    fun `borradores y respuestas rotas se ignoran`() {
        assertNull(UpdateChecker.parse(release("versionCode: 107\nSHA-256: $sha").replace("\"draft\":false", "\"draft\":true")))
        assertNull(UpdateChecker.parse("{no es json"))
        assertNull(UpdateChecker.parse("""{"message":"Not Found"}"""))
    }

    @Test
    fun `solo es nueva si su numero es mayor al instalado`() {
        val info = UpdateChecker.parse(release("versionCode: 107\nSHA-256: $sha"))!!
        assertTrue(UpdateChecker.isNewer(info, 106))
        assertFalse(UpdateChecker.isNewer(info, 107))
        assertFalse(UpdateChecker.isNewer(info, 200))
    }
}
