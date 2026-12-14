package app.controlfinanciero

import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.data.db.MerchantRuleEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.FreedomSummary
import app.controlfinanciero.domain.Suggestions
import app.controlfinanciero.widget.FreeWidget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class SuggestionsTest {
    private val rules = listOf(
        MerchantRuleEntity("carla ruiz torres", 3),
        MerchantRuleEntity("bodega la esquina", 1),
        MerchantRuleEntity("juan paredes", 5),
    )

    @Test
    fun `la categoria aprendida de una persona vale aunque el aviso recorte su nombre`() {
        assertEquals(3L, Suggestions.learnedCategory("carla ruiz torres", rules))
        assertEquals(3L, Suggestions.learnedCategory("carla rui", rules))
        assertEquals(3L, Suggestions.learnedCategory("carla ruiz", rules))
        // Al revés: se aprendió con el nombre recortado y llega completo.
        assertEquals(7L, Suggestions.learnedCategory("maria lopez diaz", listOf(MerchantRuleEntity("maria lop", 7))))
    }

    @Test
    fun `otra persona con el mismo nombre de pila no hereda la categoria`() {
        assertNull(Suggestions.learnedCategory("carla mendoza", rules))
        assertNull(Suggestions.learnedCategory("juan perez", rules))
        // Un solo nombre no alcanza para saber quién es.
        assertNull(Suggestions.learnedCategory("carla", rules))
        assertNull(Suggestions.learnedCategory("bodega", rules))
    }

    @Test
    fun `se sugieren la categoria aprendida y luego las mas usadas`() {
        val now = 1_000L * 24 * 3_600_000
        fun category(id: Long, kind: CategoryKind = CategoryKind.EXPENSE, archived: Boolean = false) =
            CategoryEntity(id = id, name = "C$id", kind = kind, icon = "more", color = 0, archived = archived)
        val categories = listOf(category(1), category(2), category(3), category(4), category(5, archived = true), category(9, CategoryKind.INCOME))
        fun spent(categoryId: Long?, daysAgo: Long = 1) =
            TransactionEntity(amountCents = 100, type = TxType.EXPENSE, occurredAt = now - daysAgo * 24 * 3_600_000, accountId = 1, categoryId = categoryId)
        val txs = listOf(spent(2), spent(2), spent(2), spent(1), spent(1), spent(4), spent(5), spent(5), spent(5), spent(5), spent(null), spent(3, daysAgo = 200))

        assertEquals(listOf(2L, 1L, 4L), Suggestions.forExpense(null, txs, categories, now).map { it.id })
        assertEquals(listOf(4L, 2L, 1L), Suggestions.forExpense(4, txs, categories, now).map { it.id })
        // Una categoría archivada o de ingreso no se ofrece aunque sea la aprendida.
        assertEquals(listOf(2L, 1L, 4L), Suggestions.forExpense(5, txs, categories, now).map { it.id })
        assertEquals(emptyList<Long>(), Suggestions.forExpense(null, emptyList(), categories, now).map { it.id })
    }

    @Test
    fun `el widget no muestra montos con el bloqueo activado`() {
        val freedom = FreedomSummary(120_000, emptyList(), 90_000, LocalDate.of(2026, 12, 30), true, 16, 5_625)
        assertEquals("S/ 900.00" to "S/ 56.25 por día hasta el 30 dic", FreeWidget.texts(freedom, locked = false))
        assertEquals("S/ •••" to "Abre la app para verlo", FreeWidget.texts(freedom, locked = true))
        val short = freedom.copy(freeCents = -5_000, perDayCents = 0, untilIsIncome = false)
        assertEquals("-S/ 50.00" to "Te faltan para lo comprometido", FreeWidget.texts(short, locked = false))
    }
}
