package app.controlfinanciero.capture

import app.controlfinanciero.core.Money
import app.controlfinanciero.core.normalizedKey
import java.time.ZoneId
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.InstallmentPlanEntity
import app.controlfinanciero.data.db.ParserRuleEntity
import app.controlfinanciero.data.db.TxType
import java.util.regex.Pattern

data class ParsedMovement(
    val amountCents: Long,
    val type: TxType,
    val party: String?,
    val creditCard: Boolean,
    val ruleName: String,
    /** Abono a la propia tarjeta de crédito: baja la deuda, no es un gasto. */
    val cardPayment: Boolean = false,
)

/** Lectura de avisos de pago. Lógica pura, sin dependencias de Android, para poder probarla. */
object MovementParser {

    private val amountPattern: Pattern =
        Pattern.compile("(?:S/\\.?|PEN)\\s*(\\d[\\d.,]*)", Pattern.CASE_INSENSITIVE)

    private val expensePartyPatterns = listOf(
        Pattern.compile("\\ben\\s+([A-Z0-9][\\p{L}0-9 *&'._-]{2,40})"),
        Pattern.compile("\\ba\\s+(\\p{Lu}[\\p{L} .'-]{2,40})"),
    )
    private val incomePartyPatterns = listOf(
        Pattern.compile("(?:Yape!\\s*)?(\\p{Lu}[\\p{L} .'*-]{2,40}?)\\s+te\\s+(?:envi|yape|pline|transfi|deposit)", Pattern.CASE_INSENSITIVE),
        Pattern.compile("\\bde\\s+(\\p{Lu}[\\p{L} .'-]{2,40})"),
    )
    private val creditCardHints = listOf("tarjeta de credito", "tarjeta credito", "t. credito", "tc ", "tdc", "cmr")

    /** "Pagaste S/ 48,41 a tu CMR …", "Abonaste S/ 50.00 a tu tarjeta de crédito". */
    private val cardPaymentPattern: Pattern = Pattern.compile(
        "\\b(?:pagaste|abonaste|pago|abono)(?:\\s+de)?\\s+(?:S/\\.?|PEN)\\s*(\\d[\\d.,]*)\\s+a\\s+tu\\s+(?:cmr|tarjeta)",
        Pattern.CASE_INSENSITIVE,
    )

    /** Monto de un aviso de pago a la propia tarjeta, o null si el texto no es eso. */
    fun cardPaymentAmount(text: String): Long? {
        val matcher = cardPaymentPattern.matcher(text)
        return if (matcher.find()) Money.parse(matcher.group(1).orEmpty())?.takeIf { it > 0 } else null
    }

    fun containsAmount(text: String): Boolean = amountPattern.matcher(text).find()

    /**
     * Texto de una notificación que se entrega a las reglas. Si el cuerpo ya trae el monto, el
     * título sobra y estorba: Yape manda "Confirmación de Pago" como título y, pegado delante,
     * terminaba dentro del nombre de quien paga. El título solo se usa cuando el monto está ahí.
     */
    fun notificationText(title: String?, text: String): String {
        val cleanTitle = title?.takeIf { it.isNotBlank() }
        return if (cleanTitle == null || containsAmount(text)) text else "$cleanTitle. $text"
    }

    fun extractAmount(text: String): Long? {
        val matcher = amountPattern.matcher(text)
        while (matcher.find()) {
            Money.parse(matcher.group(1).orEmpty())?.takeIf { it > 0 }?.let { return it }
        }
        return null
    }

    /**
     * Aplica las reglas en orden; gana la primera que coincide. [sourceKey] limita las reglas
     * atadas a una app concreta. Devuelve null si ninguna regla reconoce el texto.
     */
    fun parse(text: String, rules: List<ParserRuleEntity>, sourceKey: String? = null): ParsedMovement? {
        // El pago a la propia tarjeta va antes que las reglas: si no, "pagaste" lo volvía un gasto.
        cardPaymentAmount(text)?.let { amount ->
            return ParsedMovement(amount, TxType.TRANSFER, party = null, creditCard = true, ruleName = "Pago de tarjeta", cardPayment = true)
        }
        val normalized = text.normalizedKey()
        for (rule in rules) {
            if (!rule.enabled) continue
            if (rule.sourceKey != null && rule.sourceKey != sourceKey) continue
            if (rule.direction == TxType.TRANSFER) continue
            val keywords = rule.keywords.split(',').map { it.normalizedKey() }.filter { it.isNotEmpty() }
            if (keywords.isEmpty() && rule.pattern.isNullOrBlank()) continue
            if (!keywords.all { normalized.contains(it) }) continue

            var amount: Long? = null
            var party: String? = null
            if (!rule.pattern.isNullOrBlank()) {
                val matcher = runCatching {
                    Pattern.compile(rule.pattern, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE).matcher(text)
                }.getOrNull()
                if (matcher != null && matcher.find()) {
                    amount = runCatching { matcher.group("amount") }.getOrNull()?.let(Money::parse)
                    party = runCatching { matcher.group("party") }.getOrNull()
                } else if (keywords.isEmpty()) {
                    continue
                }
            }
            amount = amount ?: extractAmount(text) ?: continue
            if (amount <= 0) continue
            party = party ?: guessParty(text, rule.direction)

            return ParsedMovement(
                amountCents = amount,
                type = rule.direction,
                party = party?.let(::cleanParty),
                creditCard = creditCardHints.any { normalized.contains(it) },
                ruleName = rule.name,
            )
        }
        return null
    }

    private fun guessParty(text: String, direction: TxType): String? {
        val patterns = if (direction == TxType.INCOME) incomePartyPatterns else expensePartyPatterns
        for (pattern in patterns) {
            val matcher = pattern.matcher(text)
            if (matcher.find()) return matcher.group(1)
        }
        return null
    }

    private fun cleanParty(raw: String): String? =
        raw.replace(Regex("\\s+"), " ")
            .trim(' ', '.', ',', '-', '*', '!')
            .take(40)
            .takeIf { it.length >= 2 }

    /**
     * Un aviso es repetido si la misma fuente ya mandó el mismo texto hace poco (la app actualizó
     * su notificación), o si otra fuente ya registró el mismo monto y sentido en la ventana
     * (por ejemplo, notificación de la app y SMS del banco por el mismo consumo).
     */
    fun isCrossSourceDuplicate(
        sourceKey: String,
        postedAt: Long,
        existing: List<Pair<String?, Long>>,
        windowMillis: Long = CROSS_SOURCE_WINDOW,
    ): Boolean = existing.any { (otherSource, at) ->
        otherSource != sourceKey && kotlin.math.abs(at - postedAt) <= windowMillis
    }

    /**
     * Un consumo con tarjeta que ya está anotado: el mismo monto en la misma tarjeta, registrado a
     * mano o importado del banco, con fecha de ese día o de los vecinos (el banco a veces fecha el
     * consumo un día después). Devuelve el más cercano, o null si no hay.
     */
    fun alreadyEntered(postedAt: Long, entered: List<TransactionEntity>, zone: ZoneId = Dates.zone()): TransactionEntity? {
        val day = Dates.toDate(postedAt, zone).toEpochDay()
        return entered
            .filter { kotlin.math.abs(Dates.toDate(it.occurredAt, zone).toEpochDay() - day) <= 1 }
            .minByOrNull { kotlin.math.abs(it.occurredAt - postedAt) }
    }

    private val incomeHints = listOf("recib", "abon", "deposit", "te envi", "te transf", "te pag", "ingres", "devol", "reembols")

    /**
     * Borrador de regla a partir de un aviso que nadie supo leer: las palabras fijas del mensaje
     * (las que van en minúscula; los nombres y comercios cambian de un aviso a otro) y si parece
     * plata que entra. El usuario lo revisa antes de guardar.
     */
    fun suggestRule(text: String): Pair<String, TxType> {
        val beforeAmount = amountPattern.matcher(text).let { if (it.find()) text.substring(0, it.start()) else text }
        fun fixedWords(part: String): List<String> {
            val all = part.split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
            // La primera palabra va en mayúscula aunque sea fija ("Débito automático…"); si la que
            // sigue también, es un nombre ("Carlos Ruiz…") y solo se usa cuando no hay otra.
            val opening = all.firstOrNull()?.takeIf { all.getOrNull(1)?.first()?.isLowerCase() == true }
            val fixed = listOfNotNull(opening) + all.drop(1).filter { it.first().isLowerCase() }
            return fixed.filter { it.length >= 5 }.ifEmpty { all.filter { it.length >= 5 }.take(1) }.map { it.normalizedKey() }.distinct()
        }
        val words = fixedWords(beforeAmount).ifEmpty { fixedWords(text) }.take(2)
        val normalized = text.normalizedKey()
        val direction = if (incomeHints.any { normalized.contains(it) }) TxType.INCOME else TxType.EXPENSE
        return words.joinToString(", ") to direction
    }

    /**
     * Una compra en cuotas ya anotada a mano cuyo total es el monto del aviso: el banco avisa el
     * total, pero en la app está repartido en cuotas. Vale si se anotó o empieza a cobrarse ese
     * día o los vecinos. [plans] ya viene filtrado por tarjeta y total.
     */
    fun planAlreadyEntered(postedAt: Long, plans: List<InstallmentPlanEntity>, zone: ZoneId = Dates.zone()): InstallmentPlanEntity? {
        val day = Dates.toDate(postedAt, zone).toEpochDay()
        return plans
            .filter {
                kotlin.math.abs(Dates.toDate(it.createdAt, zone).toEpochDay() - day) <= 1 || kotlin.math.abs(it.firstChargeEpochDay - day) <= 1
            }
            .minByOrNull { kotlin.math.abs(it.createdAt - postedAt) }
    }

    const val CROSS_SOURCE_WINDOW = 3 * 60_000L
    const val SAME_TEXT_WINDOW = 2 * 60_000L
}
