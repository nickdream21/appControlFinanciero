package app.controlfinanciero.domain

import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.data.db.MerchantRuleEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType

/** Qué categoría proponer para un movimiento captado. Lógica pura. */
object Suggestions {

    /**
     * Categoría aprendida para [partyKey] (nombre ya normalizado). Además de la coincidencia
     * exacta, reconoce a la misma persona cuando el aviso recorta su nombre: "jackeline per*"
     * y "jackeline perez quispe" son la misma.
     */
    fun learnedCategory(partyKey: String, rules: List<MerchantRuleEntity>): Long? {
        rules.firstOrNull { it.merchantKey == partyKey }?.let { return it.categoryId }
        val words = words(partyKey)
        if (words.size < 2) return null
        return rules.firstOrNull { rule ->
            val other = words(rule.merchantKey)
            other.size >= 2 && samePerson(words, other)
        }?.categoryId
    }

    private fun words(key: String): List<String> = key.split(Regex("[^\\p{L}0-9]+")).filter { it.isNotEmpty() }

    /** Cada palabra del nombre más corto es el inicio (o la versión completa) de la del más largo. */
    private fun samePerson(a: List<String>, b: List<String>): Boolean {
        val (short, long) = if (a.size <= b.size) a to b else b to a
        return short.first().length >= 3 && short.indices.all { long[it].startsWith(short[it]) || short[it].startsWith(long[it]) }
    }

    /**
     * Hasta [limit] categorías para confirmar un gasto captado desde su aviso: primero la
     * aprendida para ese comercio o persona, luego las más usadas en los últimos 90 días.
     */
    fun forExpense(
        learned: Long?,
        txs: List<TransactionEntity>,
        categories: List<CategoryEntity>,
        now: Long,
        limit: Int = 3,
    ): List<CategoryEntity> {
        val usable = categories.filter { it.kind == CategoryKind.EXPENSE && !it.archived }.associateBy { it.id }
        val since = now - 90L * 24 * 3_600_000
        val frequent = txs.asSequence()
            .filter { it.type == TxType.EXPENSE && it.status == TxStatus.CONFIRMED && it.occurredAt in since..now && it.categoryId in usable }
            .groupingBy { it.categoryId!! }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }
        return (listOfNotNull(learned) + frequent).distinct().mapNotNull(usable::get).take(limit)
    }
}
