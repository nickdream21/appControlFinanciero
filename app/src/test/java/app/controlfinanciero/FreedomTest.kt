package app.controlfinanciero

import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.Bills
import app.controlfinanciero.domain.Freedom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class FreedomTest {
    private val zone = ZoneId.of("America/Lima")
    private val today = LocalDate.of(2026, 12, 14)
    private val now = Dates.noon(today, zone)

    private val bank = AccountEntity(id = 1, name = "Banco", type = AccountType.BANK, initialBalanceCents = 100_000)
    private val wallet = AccountEntity(id = 2, name = "Billetera", type = AccountType.WALLET, initialBalanceCents = 20_000)
    private val friend = AccountEntity(id = 3, name = "Ana", type = AccountType.PERSON, initialBalanceCents = -10_000)
    private val debtor = AccountEntity(id = 4, name = "Luis", type = AccountType.PERSON, initialBalanceCents = 5_000)
    private val card = AccountEntity(id = 5, name = "Tarjeta", type = AccountType.CREDIT_CARD, closingDay = 10, dueDay = 5)

    private fun tx(day: Int, cents: Long, type: TxType = TxType.EXPENSE, account: Long = 1, merchant: String? = null, month: Int = 12) =
        TransactionEntity(
            amountCents = cents, type = type, occurredAt = Dates.noon(LocalDate.of(2026, month, day), zone), accountId = account, merchant = merchant,
        )

    private fun compute(accounts: List<AccountEntity>, txs: List<TransactionEntity> = emptyList(), bills: List<BillEntity> = emptyList()) =
        Freedom.compute(accounts, txs, bills, emptyMap(), today, now, zone)

    @Test
    fun `sin compromisos lo libre es lo disponible repartido hasta fin de mes`() {
        val f = compute(listOf(bank, wallet))
        assertEquals(120_000L, f.availableCents)
        assertEquals(120_000L, f.freeCents)
        assertTrue(f.lines.isEmpty())
        assertFalse(f.untilIsIncome)
        assertEquals(LocalDate.of(2027, 1, 1), f.until)
        // Del 14 al 31 son 18 días.
        assertEquals(18L, f.days)
        assertEquals(120_000L / 18, f.perDayCents)
    }

    @Test
    fun `se resta lo que debo a personas y no se suma lo que me deben`() {
        val f = compute(listOf(bank, friend, debtor))
        assertEquals(100_000L, f.availableCents)
        assertEquals(90_000L, f.freeCents)
        assertEquals(listOf("Le debes a Ana"), f.lines.map { it.label })
    }

    @Test
    fun `se restan los pagos fijos que faltan con solo la parte propia`() {
        val bills = listOf(
            BillEntity(id = 1, name = "Celular", amountCents = 4_990, dueDay = 10),
            BillEntity(id = 2, name = "TeleStream", amountCents = 8_500, dueDay = 20, sharedAmong = 3),
            BillEntity(id = 3, name = "Fibra", amountCents = 8_000, dueDay = 25),
            BillEntity(id = 4, name = "Gimnasio", dueDay = 28),
        )
        // La fibra ya se pagó; el gimnasio no tiene monto y no se puede restar.
        val f = compute(listOf(bank), listOf(tx(12, 8_000, merchant = "FIBRA SAC")), bills)
        assertEquals(92_000L, f.availableCents)
        assertEquals(92_000L - 4_990 - 2_833, f.freeCents)
        assertEquals(listOf("Celular · venció el 10", "TeleStream · vence el 20"), f.lines.map { it.label })
    }

    @Test
    fun `con sueldo se calcula hasta el dia de pago`() {
        val salary = BillEntity(id = 9, name = "Sueldo", amountCents = 250_000, dueDay = 30, income = true, accountId = 1)
        val f = compute(listOf(bank), bills = listOf(salary))
        assertTrue(f.untilIsIncome)
        assertEquals(LocalDate.of(2026, 12, 30), f.until)
        assertEquals(16L, f.days)
        assertEquals(100_000L, f.freeCents)
        assertEquals(6_250L, f.perDayCents)
    }

    @Test
    fun `si el sueldo ya llego se mira al del mes que viene y sus pagos previos`() {
        val salary = BillEntity(id = 9, name = "Sueldo", amountCents = 250_000, dueDay = 10, income = true, accountId = 1)
        val early = BillEntity(id = 1, name = "Alquiler", amountCents = 60_000, dueDay = 5)
        val late = BillEntity(id = 2, name = "Celular", amountCents = 4_990, dueDay = 20)
        val f = compute(listOf(bank), listOf(tx(10, 250_000, TxType.INCOME)), listOf(salary, early, late))
        assertEquals(LocalDate.of(2027, 1, 10), f.until)
        // Alquiler de diciembre (vencido, sin pagar), celular de diciembre y alquiler de enero, que vence antes del sueldo.
        assertEquals(listOf(60_000L, 4_990L, 60_000L), f.lines.map { it.cents })
        assertEquals(350_000L - 124_990, f.freeCents)
    }

    @Test
    fun `se resta lo que toca pagar de la tarjeta antes del proximo ingreso`() {
        // Cierre el 10, pago el 5: lo consumido hasta el 10 de diciembre vence el 5 de enero.
        val txs = listOf(tx(1, 30_000, account = 5), tx(12, 9_000, account = 5))
        val untilMonthEnd = compute(listOf(bank, card), txs)
        assertEquals(100_000L, untilMonthEnd.freeCents)

        val salary = BillEntity(id = 9, name = "Sueldo", amountCents = 250_000, dueDay = 10, income = true)
        val f = compute(listOf(bank, card), txs + tx(10, 250_000, TxType.INCOME), listOf(salary))
        assertEquals(LocalDate.of(2027, 1, 10), f.until)
        assertEquals(listOf(30_000L), f.lines.map { it.cents })
        assertEquals(350_000L - 30_000, f.freeCents)
    }

    @Test
    fun `si lo comprometido supera lo disponible lo libre es negativo y no hay gasto diario`() {
        val f = compute(listOf(wallet, friend), bills = listOf(BillEntity(id = 1, name = "Celular", amountCents = 14_990, dueDay = 20)))
        assertEquals(-4_990L, f.freeCents)
        assertEquals(0L, f.perDayCents)
    }

    @Test
    fun `un ingreso fijo se da por recibido por nombre categoria o monto parecido`() {
        val salary = BillEntity(id = 9, name = "Sueldo", amountCents = 250_000, dueDay = 30, income = true, accountId = 1, categoryId = 7)
        assertTrue(Bills.matches(salary, tx(30, 100, TxType.INCOME, merchant = "Sueldo diciembre"), emptyMap()))
        assertTrue(Bills.matches(salary, tx(30, 100, TxType.INCOME).copy(categoryId = 7), emptyMap()))
        assertTrue(Bills.matches(salary, tx(30, 248_000, TxType.INCOME, merchant = "EMPRESA SAC"), emptyMap()))
        assertFalse(Bills.matches(salary, tx(30, 248_000, TxType.INCOME, account = 2), emptyMap()))
        assertFalse(Bills.matches(salary, tx(30, 100_000, TxType.INCOME), emptyMap()))
        // Un gasto por ese monto no es el sueldo, ni un ingreso paga un servicio.
        assertFalse(Bills.matches(salary, tx(30, 250_000), emptyMap()))
        assertFalse(Bills.matches(BillEntity(name = "Celular", amountCents = 4_990, dueDay = 10), tx(10, 4_990, TxType.INCOME), emptyMap()))
    }

    @Test
    fun `el proximo ingreso es el de este mes si aun no llega`() {
        val salary = BillEntity(id = 9, name = "Sueldo", amountCents = 250_000, dueDay = 14, income = true)
        fun next(txs: List<TransactionEntity>, bill: BillEntity = salary) =
            Bills.nextIncome(Bills.statuses(listOf(bill), txs, emptyMap(), today, zone), today)
        assertEquals(today, next(emptyList()))
        assertEquals(LocalDate.of(2027, 1, 14), next(listOf(tx(14, 250_000, TxType.INCOME))))
        // Se pasó la fecha y no se registró: se mira al del mes que viene.
        assertEquals(LocalDate.of(2027, 1, 10), next(emptyList(), salary.copy(dueDay = 10)))
        assertNull(Bills.nextIncome(emptyList(), today))
    }
}
