package app.controlfinanciero.capture

import app.controlfinanciero.core.Money
import app.controlfinanciero.core.normalizedKey
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Un consumo leído de la lista de movimientos de la tarjeta en la app del banco. */
data class StatementItem(
    val date: LocalDate,
    val merchant: String,
    val cents: Long,
    val installmentNumber: Int = 1,
    val installments: Int = 1,
    /** El banco aún lo muestra como pendiente de confirmar. */
    val pending: Boolean = false,
)

data class Statement(val items: List<StatementItem>, val paymentsSkipped: Int)

/**
 * Lista de consumos leída de una captura compartida, a la espera de que el usuario la revise
 * dentro de la app (detrás del bloqueo). Vive solo en memoria.
 */
@Singleton
class StatementInbox @Inject constructor() {
    private val _pending = MutableStateFlow<Statement?>(null)
    val pending: StateFlow<Statement?> = _pending

    fun offer(statement: Statement) { _pending.value = statement }
    fun clear() { _pending.value = null }
}

/**
 * Lee una captura de la lista de consumos de la tarjeta (por ejemplo "No facturados" de la app del
 * banco). Recibe el texto ya ordenado por filas, de arriba abajo. Lógica pura para poder probarla.
 */
object StatementParser {

    private val amount = Regex("(-)?\\s*[Ss5]/\\.?\\s*(\\d[\\d.,]*)")
    private val dateHeader = Regex("(\\d{1,2})\\s+de\\s+(enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|setiembre|octubre|noviembre|diciembre)")
    private val quota = Regex("cuota\\s+(\\d{1,2})\\s*/\\s*(\\d{1,2})", RegexOption.IGNORE_CASE)
    private val months = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
    private val markers = listOf("facturados", "pendientes de confirm", "proxima facturacion", "periodo desde")
    private val summary = listOf("utilizado", "disponible", "pago total", "pago minimo", "linea", "ultimo dia", "estado de cuenta", "no hay mas")
    private val prefixes = listOf("compra en cuotas", "compra internacional", "compra")

    fun parse(text: String, today: LocalDate): Statement {
        val items = mutableListOf<StatementItem>()
        var payments = 0
        var started = false
        var date: LocalDate? = null
        var carry: String? = null
        var lastIsFresh = false // el consumo anterior viene de la fila inmediatamente superior

        for (row in text.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            val key = row.normalizedKey()
            val header = dateHeader.find(key)
            val amounts = amount.findAll(row).toList()

            val newDate = when {
                header != null && amounts.isEmpty() -> resolveDate(header.groupValues[1].toInt(), header.groupValues[2], today)
                key == "hoy" -> today
                key == "ayer" -> today.minusDays(1)
                else -> null
            }
            if (newDate != null || markers.any(key::contains)) {
                if (newDate != null) date = newDate
                started = true
                lastIsFresh = false
                carry = null
                continue
            }
            if (!started || summary.any(key::contains) || amounts.size >= 2) {
                lastIsFresh = false
                continue
            }

            if (amounts.size == 1) {
                val match = amounts.first()
                val cents = Money.parse(match.groupValues[2])?.takeIf { it > 0 }
                val before = row.substring(0, match.range.first).trim()
                val after = row.substring(match.range.last + 1)
                val name = before.ifBlank { carry.orEmpty() }
                carry = null
                lastIsFresh = false
                if (cents == null) continue
                if (match.groupValues[1] == "-" || name.normalizedKey().contains("pago tarjeta")) {
                    payments++
                    continue
                }
                val parts = quota.find(after)
                items += StatementItem(
                    date = date ?: today,
                    merchant = clean(name),
                    cents = cents,
                    installmentNumber = parts?.groupValues?.get(1)?.toIntOrNull() ?: 1,
                    installments = parts?.groupValues?.get(2)?.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                    pending = after.normalizedKey().contains("pendiente"),
                )
                lastIsFresh = true
                continue
            }

            // Fila sin monto: completa el consumo de arriba (cuota, estado o segunda línea del nombre).
            val last = items.lastOrNull()
            if (last == null || !lastIsFresh) {
                carry = row
                continue
            }
            val parts = quota.find(row)
            val rest = row.replace(quota, " ").replace(Regex("pendiente", RegexOption.IGNORE_CASE), " ").trim()
            items[items.lastIndex] = last.copy(
                merchant = if (rest.isBlank()) last.merchant else clean("${last.merchant} $rest"),
                installmentNumber = parts?.groupValues?.get(1)?.toIntOrNull() ?: last.installmentNumber,
                installments = parts?.groupValues?.get(2)?.toIntOrNull()?.coerceAtLeast(1) ?: last.installments,
                pending = last.pending || key.contains("pendiente"),
            )
            lastIsFresh = false
        }
        return Statement(items.filter { it.merchant.isNotBlank() }, payments)
    }

    /** La fecha más reciente con ese día y mes que no quede en el futuro. */
    private fun resolveDate(day: Int, monthName: String, today: LocalDate): LocalDate {
        val month = months.indexOf(if (monthName == "setiembre") "septiembre" else monthName) + 1
        val thisYear = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return today
        return if (thisYear.isAfter(today)) thisYear.minusYears(1) else thisYear
    }

    private fun clean(raw: String): String {
        // Fuera los restos de otra columna y el texto del logo repetido delante ("TOTTUS Tottus").
        var name = raw.replace(quota, " ").replace(Regex("\\s+"), " ").trim()
        val words = name.split(' ')
        if (words.size >= 2 && words[0].equals(words[1], ignoreCase = true)) name = words.drop(1).joinToString(" ")
        val key = name.lowercase()
        val full = name
        prefixes.firstOrNull { key == it || key.startsWith("$it ") }?.let { name = name.substring(it.length).trim() }
        // Si el nombre era solo el prefijo ("Compra En Cuotas"), se conserva hasta que llegue el resto.
        return name.ifBlank { full }.trim(' ', '.', ',', '-', '*').take(40)
    }
}
