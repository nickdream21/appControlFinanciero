package app.controlfinanciero

import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.BudgetEntity
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.Advice
import app.controlfinanciero.domain.AdviceInput
import app.controlfinanciero.domain.AdviceKind
import app.controlfinanciero.domain.AdviceTarget
import app.controlfinanciero.domain.Advisor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AdvisorTest {
    private val zone = ZoneId.of("America/Lima")
    private val today = LocalDate.of(2026, 12, 13)
    private val bank = AccountEntity(id = 1, name = "Cuenta", type = AccountType.BANK)
    private val card = AccountEntity(id = 2, name = "Tarjeta", type = AccountType.CREDIT_CARD, creditLimitCents = 400_000, closingDay = 24, dueDay = 20)
    private val food = CategoryEntity(id = 10, name = "Comida", kind = CategoryKind.EXPENSE, icon = "restaurant", color = 0)

    private fun at(date: LocalDate) = Dates.startOfDay(date, zone) + 3_600_000

    private fun tx(date: LocalDate, cents: Long, type: TxType = TxType.EXPENSE, account: Long = 1, category: Long? = null, status: TxStatus = TxStatus.CONFIRMED) =
        TransactionEntity(amountCents = cents, type = type, occurredAt = at(date), accountId = account, categoryId = category, status = status)

    private fun advise(
        txs: List<TransactionEntity> = emptyList(),
        budgets: List<BudgetEntity> = emptyList(),
        bills: List<BillEntity> = emptyList(),
        accounts: List<AccountEntity> = listOf(bank),
        autoBackup: Boolean = true,
        lastBackupAt: Long = at(today),
    ): List<Advice> = Advisor.advise(
        AdviceInput(today, at(today) + 1, accounts, listOf(food), txs, budgets, bills, autoBackup, lastBackupAt, zone = zone),
    )

    private fun List<Advice>.titled(fragment: String) = firstOrNull { it.title.contains(fragment) }

    @Test
    fun `todo en orden no da consejos`() {
        assertEquals(emptyList<Advice>(), advise())
    }

    @Test
    fun `pago fijo vencido es lo mas urgente y uno lejano no aparece`() {
        val list = advise(bills = listOf(BillEntity(id = 1, name = "Movilnet", dueDay = 12), BillEntity(id = 2, name = "Fibra Norte", dueDay = 31)))
        assertEquals("Paga Movilnet: venció el 12", list.first().title)
        assertEquals(AdviceTarget.BILLS, list.first().target)
        assertNull(list.titled("Fibra Norte"))
    }

    @Test
    fun `pago fijo ya pagado no se aconseja`() {
        val list = advise(bills = listOf(BillEntity(id = 1, name = "Movilnet", dueDay = 12, paidMonth = "2026-12")))
        assertNull(list.titled("Movilnet"))
    }

    @Test
    fun `sin estado pendiente la tarjeta dice cuanto toca en el proximo pago`() {
        val list = advise(txs = listOf(tx(today.minusDays(1), 4_841, account = 2)), accounts = listOf(bank, card))
        val advice = list.titled("te toca pagar")
        assertNotNull(advice)
        // Cierra el 24 de diciembre y vence el 20 de enero.
        assertTrue(advice!!.title, advice.title.contains("48.41") && advice.title.contains("20 ene"))
        assertEquals(AdviceKind.PAY, advice.kind)
        assertNull(list.titled("Abona"))
    }

    @Test
    fun `abono de mas no deja nada por pagar`() {
        val txs = listOf(
            tx(today.minusDays(1), 4_841, account = 2),
            TransactionEntity(amountCents = 5_000, type = TxType.TRANSFER, occurredAt = at(today), accountId = 1, toAccountId = 2),
        )
        assertNull(advise(txs = txs, accounts = listOf(bank, card)).titled("te toca pagar"))
    }

    @Test
    fun `uso alto de la linea de credito`() {
        val list = advise(txs = listOf(tx(today.minusDays(2), 250_000, account = 2)), accounts = listOf(bank, card))
        assertNotNull(list.titled("62 % de la línea"))
    }

    @Test
    fun `las cuotas futuras no cuentan como linea usada`() {
        // S/ 1,000 ya cargados y S/ 3,100 en cuotas de los próximos meses: usado el 25 %, no el 102 %.
        val txs = listOf(tx(today.minusDays(2), 100_000, account = 2), tx(today.plusMonths(1), 155_000, account = 2), tx(today.plusMonths(2), 155_000, account = 2))
        val list = advise(txs = txs, accounts = listOf(bank, card))
        assertNull(list.titled("% de la línea"))
        assertTrue(list.titled("te toca pagar")!!.detail.contains("3,100.00"))
    }

    @Test
    fun `tope superado y tope que se va a superar`() {
        val over = advise(txs = listOf(tx(today.minusDays(3), 14_100, category = 10)), budgets = listOf(BudgetEntity(10, 13_000)))
        assertNotNull(over.titled("Te pasaste del tope de Comida"))
        val pace = advise(txs = listOf(tx(today.minusDays(3), 9_000, category = 10)), budgets = listOf(BudgetEntity(10, 13_000)))
        assertNotNull(pace.titled("A este ritmo te pasarás del tope de Comida"))
        val fine = advise(txs = listOf(tx(today.minusDays(3), 3_000, category = 10)), budgets = listOf(BudgetEntity(10, 13_000)))
        assertNull(fine.titled("Comida"))
    }

    @Test
    fun `gastar mas de lo que entra`() {
        val txs = listOf(tx(today.minusDays(5), 100_000, TxType.INCOME), tx(today.minusDays(2), 120_000, category = 10))
        assertNotNull(advise(txs = txs, budgets = listOf(BudgetEntity(10, 900_000))).titled("gastas más de lo que entra"))
        // Con casi ningún ingreso registrado no se alarma: se pide registrarlos.
        val unregistered = listOf(tx(today.minusDays(5), 10_000, TxType.INCOME), tx(today.minusDays(2), 165_000, category = 10))
        val list = advise(txs = unregistered, budgets = listOf(BudgetEntity(10, 900_000)))
        assertNull(list.titled("gastas más de lo que entra"))
        assertNotNull(list.titled("Registra tus ingresos"))
    }

    @Test
    fun `pendientes por revisar y respaldo apagado o atrasado`() {
        assertNotNull(advise(txs = listOf(tx(today, 500, status = TxStatus.PENDING))).titled("Revisa 1 movimiento"))
        assertNotNull(advise(autoBackup = false).titled("Activa el respaldo"))
        assertNotNull(advise(lastBackupAt = at(today.minusDays(5))).titled("no se está haciendo"))
    }

    @Test
    fun `avisos de la app entran en la misma lista por urgencia`() {
        val list = Advisor.advise(
            AdviceInput(
                today, at(today) + 1, listOf(bank), listOf(food), emptyList(), emptyList(), emptyList(), true, at(today), zone = zone,
                unrecognizedCount = 2, captureOff = true, updateVersion = "1.0.9", updateDetail = "Mejoras",
            ),
        )
        assertEquals(listOf(AdviceTarget.UPDATE, AdviceTarget.CAPTURE, AdviceTarget.UNRECOGNIZED), list.map { it.target })
        assertEquals("Actualiza a la versión 1.0.9", list.first().title)
        assertEquals("2 avisos que no supe leer", list.last().title)
    }

    @Test
    fun `sin presupuestos sugiere un tope a la categoria mas grande`() {
        assertNotNull(advise(txs = listOf(tx(today.minusDays(1), 20_000, category = 10))).titled("Ponle un tope a Comida"))
    }
}
