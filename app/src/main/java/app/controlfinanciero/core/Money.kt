package app.controlfinanciero.core

import kotlin.math.abs

/** Todo el dinero de la app se maneja como céntimos de sol en un Long. */
object Money {

    /** 123450 -> "S/ 1,234.50"; negativos con "-" delante. */
    fun format(cents: Long, showPlus: Boolean = false): String {
        val magnitude = abs(cents)
        val whole = (magnitude / 100).toString().reversed().chunked(3).joinToString(",").reversed()
        val fraction = (magnitude % 100).toString().padStart(2, '0')
        val sign = when {
            cents < 0 -> "-"
            showPlus && cents > 0 -> "+"
            else -> ""
        }
        return "${sign}S/ $whole.$fraction"
    }

    /** Sin céntimos, para ejes y resúmenes: 123450 -> "S/ 1,235". */
    fun formatRounded(cents: Long): String {
        val rounded = (abs(cents) + 50) / 100
        val whole = rounded.toString().reversed().chunked(3).joinToString(",").reversed()
        return (if (cents < 0) "-" else "") + "S/ $whole"
    }

    /**
     * Interpreta un monto escrito a mano o extraído de un mensaje:
     * "20", "20.5", "1,234.50", "1.234,50", "1,500". Devuelve céntimos o null.
     */
    fun parse(raw: String): Long? {
        val s = raw.trim().replace(" ", "").trimEnd('.', ',')
        if (s.isEmpty() || s.length > 15 || !s.all { it.isDigit() || it == '.' || it == ',' }) return null
        if (!s.first().isDigit()) return null

        val lastDot = s.lastIndexOf('.')
        val lastComma = s.lastIndexOf(',')
        fun isDecimalAt(index: Int, separator: Char) =
            s.count { it == separator } == 1 && s.length - index - 1 in 1..2

        val decimalIndex = when {
            lastDot >= 0 && lastComma >= 0 -> maxOf(lastDot, lastComma)
            lastDot >= 0 -> if (isDecimalAt(lastDot, '.')) lastDot else -1
            lastComma >= 0 -> if (isDecimalAt(lastComma, ',')) lastComma else -1
            else -> -1
        }
        val wholeDigits = (if (decimalIndex >= 0) s.substring(0, decimalIndex) else s).filter { it.isDigit() }
        val fractionDigits = if (decimalIndex >= 0) {
            s.substring(decimalIndex + 1).filter { it.isDigit() }.padEnd(2, '0').take(2)
        } else {
            "00"
        }
        if (wholeDigits.isEmpty() || wholeDigits.length > 11) return null
        return wholeDigits.toLong() * 100 + fractionDigits.toLong()
    }
}
