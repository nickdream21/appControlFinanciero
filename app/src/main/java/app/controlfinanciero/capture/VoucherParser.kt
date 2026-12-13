package app.controlfinanciero.capture

import app.controlfinanciero.core.Money
import app.controlfinanciero.core.normalizedKey
import app.controlfinanciero.data.db.TxType

/**
 * Lectura de constancias compartidas como imagen (Yape, Plin, transferencias). Recibe el texto
 * que devuelve el reconocimiento de texto, que llega línea por línea y con errores típicos
 * ("S/" partido del número, tildes perdidas). Lógica pura para poder probarla.
 */
object VoucherParser {
    const val YAPE_SOURCE = "com.bcp.innovacxion.yapeapp"
    const val SHARED_SOURCE = "compartido"

    private val incomeHints = listOf("te yape", "te envio", "te pline", "recibiste", "te transfir", "te deposit")
    private val headlineHints = listOf("yapeaste", "plineaste", "enviaste", "pagaste", "transferiste", "operacion exitosa", "transferencia exitosa", "pago exitoso")
    private val bareNumber = Regex("^\\D{0,3}(\\d{1,3}(?:[.,]\\d{3})*(?:[.,]\\d{1,2})?|\\d+(?:[.,]\\d{1,2})?)$")
    private val nameLine = Regex("^[\\p{L}][\\p{L} .'*-]{2,45}$")
    private val notAName = listOf(
        "codigo", "seguridad", "destino", "origen", "yape", "plin", "fecha", "hora", "nro", "numero", "operacion",
        "datos", "transaccion", "compartir", "celular", "mensaje", "monto", "comision", "total", "exitos", "constancia",
        "banco", "cuenta", "descargar", "nuevo", "listo", "inicio",
    )

    /** Fuente a la que se atribuye la constancia, para elegir la cuenta. */
    fun sourceOf(text: String): String = if (text.normalizedKey().contains("yape")) YAPE_SOURCE else SHARED_SOURCE

    fun parse(text: String): ParsedMovement? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val keys = lines.map { it.normalizedKey() }
        val whole = keys.joinToString(" ")
        val headline = keys.indexOfFirst { key -> headlineHints.any(key::contains) }

        // El monto: primero con su "S/"; si el lector separó o perdió el símbolo, el primer número
        // suelto que aparece debajo del titular ("¡Yapeaste!").
        var amountLine = lines.indexOfFirst { MovementParser.containsAmount(it) }
        var amount = MovementParser.extractAmount(text)
        if (amount == null && headline >= 0) {
            for (index in headline + 1 until minOf(lines.size, headline + 4)) {
                val match = bareNumber.find(lines[index]) ?: continue
                amount = Money.parse(match.groupValues[1])?.takeIf { it > 0 } ?: continue
                amountLine = index
                break
            }
        }
        if (amount == null) return null

        val start = maxOf(headline, amountLine, 0) + 1
        val party = (start until lines.size).firstNotNullOfOrNull { index ->
            lines[index].takeIf { line ->
                nameLine.matches(line) && line.count { it.isLetter() } >= 3 && notAName.none(keys[index]::contains)
            }
        }

        val income = incomeHints.any(whole::contains)
        return ParsedMovement(
            amountCents = amount,
            type = if (income) TxType.INCOME else TxType.EXPENSE,
            party = party?.trim(' ', '.', '*', '-')?.take(40),
            creditCard = false,
            ruleName = "Constancia compartida",
        )
    }
}
