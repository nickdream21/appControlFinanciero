package app.controlfinanciero

import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.Bills
import app.controlfinanciero.domain.CategoryTree
import app.controlfinanciero.domain.Ledger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class BillsTest {
    private val zone = ZoneId.of("America/Lima")
    private val today = LocalDate.of(2026, 12, 13)

    private val services = CategoryEntity(id = 5, name = "Servicios", kind = CategoryKind.EXPENSE, icon = "bolt", color = 0)
    private val internet = CategoryEntity(id = 20, name = "Internet", kind = CategoryKind.EXPENSE, icon = "wifi", color = 0, parentId = 5)
    private val parents = CategoryTree.parents(listOf(services, internet))

    private fun expense(day: Int, cents: Long, merchant: String? = null, categoryId: Long? = null, month: Int = 12) = TransactionEntity(
        amountCents = cents,
        type = TxType.EXPENSE,
        occurredAt = Dates.startOfDay(LocalDate.of(2026, month, day), zone) + 3_600_000,
        accountId = 1,
        merchant = merchant,
        categoryId = categoryId,
    )

    private fun status(bill: BillEntity, vararg txs: TransactionEntity) =
        Bills.statuses(listOf(bill), txs.toList(), parents, today, zone).single()

    @Test
    fun `el dia 31 cae en el ultimo dia de los meses cortos`() {
        val bill = BillEntity(name = "Fibra Norte", dueDay = 31)
        assertEquals(LocalDate.of(2027, 2, 28), Bills.dueDate(bill, YearMonth.of(2027, 2)))
        assertEquals(LocalDate.of(2026, 12, 31), Bills.dueDate(bill, YearMonth.of(2026, 12)))
    }

    @Test
    fun `sin pago registrado queda pendiente con los dias que faltan`() {
        val s = status(BillEntity(name = "Fibra Norte", dueDay = 31), expense(10, 5_000, "Bodega"))
        assertFalse(s.paid)
        assertEquals(18, s.daysLeft)
    }

    @Test
    fun `vencido y sin pagar da dias negativos`() {
        val s = status(BillEntity(name = "Cuota tele", amountCents = 19_800, dueDay = 5))
        assertFalse(s.paid)
        assertEquals(-8, s.daysLeft)
    }

    @Test
    fun `se paga por nombre aunque el comercio traiga mas palabras`() {
        val s = status(BillEntity(name = "Celular Movilnet", dueDay = 12), expense(11, 3_990, "MOVILNET PERU SAC"))
        assertTrue(s.paid)
    }

    @Test
    fun `se paga por subcategoria pero no por la categoria principal`() {
        val bill = BillEntity(name = "Fibra Norte", dueDay = 31, categoryId = internet.id)
        assertTrue(status(bill, expense(12, 8_000, "Pago de servicio", internet.id)).paid)
        val general = BillEntity(name = "Fibra Norte", dueDay = 31, categoryId = services.id)
        assertFalse(status(general, expense(12, 8_000, "Pago de servicio", services.id)).paid)
    }

    @Test
    fun `se paga por monto exacto y no con uno distinto ni de otro mes`() {
        val bill = BillEntity(name = "Cuota tele", amountCents = 19_800, dueDay = 5)
        assertTrue(status(bill, expense(5, 19_800, "Rosa Per*")).paid)
        assertFalse(status(bill, expense(5, 19_000, "Rosa Per*")).paid)
        assertFalse(status(bill, expense(5, 19_800, "Rosa Per*", month = 11)).paid)
    }

    @Test
    fun `marcado a mano vale solo para ese mes`() {
        assertTrue(status(BillEntity(name = "Fibra Norte", dueDay = 31, paidMonth = "2026-12")).paid)
        assertFalse(status(BillEntity(name = "Fibra Norte", dueDay = 31, paidMonth = "2026-11")).paid)
    }

    @Test
    fun `lo gastado en una subcategoria suma a la principal`() {
        val txs = listOf(expense(3, 8_000, categoryId = internet.id), expense(4, 2_000, categoryId = services.id))
        val summary = Ledger.monthSummary(txs, YearMonth.of(2026, 12), TxType.EXPENSE, zone, parents)
        assertEquals(mapOf<Long?, Long>(services.id to 10_000L), summary.byCategory)
    }

    @Test
    fun `un pago repartido entre tres cuenta solo la parte propia`() {
        val tv = BillEntity(id = 9, name = "TeleStream", amountCents = 8_500, dueDay = 14, sharedAmong = 3)
        assertEquals(2_833L, Bills.share(tv))
        assertEquals(8_500L, Bills.share(8_500, 1))
        // Se marca pagado tanto si se anotó el cobro completo como solo la parte propia.
        assertTrue(status(tv, expense(14, 8_500)).paid)
        assertTrue(status(tv, expense(14, 2_833)).paid)
        assertFalse(status(tv, expense(14, 2_900)).paid)
    }
}
