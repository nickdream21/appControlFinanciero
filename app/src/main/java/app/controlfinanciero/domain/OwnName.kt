package app.controlfinanciero.domain

import java.text.Normalizer

/**
 * Reconoce cuando quien "te transfirió" eres tú mismo: plata que pasa de una cuenta tuya a otra,
 * que no es un ingreso ni un gasto.
 */
object OwnName {
    /**
     * [party] es el nombre que trae el aviso; [owner], el nombre del usuario como figura en sus
     * bancos. Coinciden si al menos dos palabras del aviso están en el nombre del usuario; las
     * recortadas con asterisco ("Per*") valen como inicio de palabra.
     */
    fun matches(party: String?, owner: String?): Boolean {
        val own = words(owner.orEmpty()).map { it.trimEnd('*') }.filter { it.length >= 2 }
        val seen = words(party.orEmpty()).filter { it.trimEnd('*').length >= 2 }
        if (own.size < 2 || seen.size < 2) return false
        return seen.all { word ->
            if (word.endsWith("*")) own.any { it.startsWith(word.trimEnd('*')) } else word in own
        }
    }

    private fun words(text: String): List<String> =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .split(Regex("[^a-z0-9*]+"))
            .filter { it.isNotEmpty() }
}
