package app.controlfinanciero.domain

import java.text.Normalizer

/** Medio por el que salió o entró la plata: Yape, Plin, el banco, efectivo… */
object Channels {
    const val YAPE = "Yape"
    const val PLIN = "Plin"
    private const val YAPE_PACKAGE = "com.bcp.innovacxion.yapeapp"

    /** Opciones al registrar a mano. */
    val manual = listOf(YAPE, PLIN, "Tarjeta", "Efectivo", "Transferencia")

    /**
     * Medio de un aviso o constancia. Plin no tiene app propia (llega desde la app de cada banco),
     * así que se reconoce por el texto; el resto toma el nombre de la app de origen.
     */
    fun detect(text: String, sourceKey: String, sourceLabel: String?): String? {
        val plain = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
        return when {
            Regex("\\bplin").containsMatchIn(plain) -> PLIN
            sourceKey == YAPE_PACKAGE || Regex("\\byape").containsMatchIn(plain) -> YAPE
            sourceKey == "sms" || sourceKey == "compartido" -> null
            else -> sourceLabel?.takeIf { it.isNotBlank() }
        }
    }
}
