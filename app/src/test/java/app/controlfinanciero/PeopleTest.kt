package app.controlfinanciero

import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.Freedom
import app.controlfinanciero.domain.Ledger
import app.controlfinanciero.domain.People
import app.controlfinanciero.domain.Upcoming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class PeopleTest {
    private val zone = ZoneId.of("America/Lima")
    private val today = LocalDate.of(2026, 12, 14)
    private val now = Dates.noon(today, zone)

    private val bank = AccountEntity(id = 1, name = "Banco", type = AccountType.BANK, initialBalanceCents = 50_000)
    private val rosa = AccountEntity(id = 2, name = "Rosa", type = AccountType.PERSON, initialBalanceCents = 2_834)
    private val luis = AccountEntity(id = 3, name = "Luis Ramos", type = AccountType.PERSON, initialBalanceCents = -10_000)
    private val general = AccountEntity(id = 4, name = "Me deben", type = AccountType.PERSON)
    private val card = AccountEntity(id = 5, name = "Tarjeta", type = AccountType.CREDIT_CARD, closingDay = 10, dueDay = 5)
    private val accounts = listOf(bank, rosa, luis, general, card)

    private fun debts(txs: List<TransactionEntity> = emptyList()) = People.debts(accounts, Ledger.balances(accounts, txs, now))

    @Test
    fun `las deudas pendientes van primero de mayor a menor`() {
        assertEquals(listOf("Luis Ramos", "Rosa", "Me deben"), debts().map { it.account.name })
        assertEquals(listOf(-10_000L, 2_834L, 0L), debts().map { it.balanceCents })
    }

    @Test
    fun `ya me pago deja la deuda en cero y sube el saldo de la cuenta`() {
        val paid = TransactionEntity(amountCents = 2_834, type = TxType.TRANSFER, occurredAt = now - 1, accountId = rosa.id, toAccountId = bank.id)
        val balances = Ledger.balances(accounts, listOf(paid), now)
        assertEquals(0L, balances[rosa.id])
        assertEquals(52_834L, balances[bank.id])
    }

    @Test
    fun `un pago captado de quien te debe se reconoce por su nombre`() {
        assertEquals("Rosa", People.debtorFor("ROSA PEREZ QUISPE", debts())?.account?.name)
        assertEquals("Rosa", People.debtorFor("Rosa Per", debts())?.account?.name)
        // A Luis se le debe, no debe él; y un desconocido no es nadie.
        assertNull(People.debtorFor("Luis Ramos", debts()))
        assertNull(People.debtorFor("Rosario Diaz", debts()))
        assertNull(People.debtorFor(null, debts()))
        // Cuando ya pagó, lo siguiente que mande es un ingreso normal.
        val paid = TransactionEntity(amountCents = 2_834, type = TxType.TRANSFER, occurredAt = now - 1, accountId = rosa.id, toAccountId = bank.id)
        assertNull(People.debtorFor("Rosa Perez", debts(listOf(paid))))
    }

    @Test
    fun `lo que pusiste por los demas se reparte en partes con los centimos sobrantes al inicio`() {
        assertEquals(listOf(2_834L, 2_833L), People.split(5_667, 2))
        assertEquals(listOf(100L), People.split(100, 1))
        assertEquals(emptyList<Long>(), People.split(100, 0))
    }

    @Test
    fun `el mensaje para cobrar usa el primer nombre y el monto`() {
        assertEquals("Hola Luis, te recuerdo que tienes pendiente S/ 28.34 conmigo. ¡Gracias!", People.reminderText("Luis Ramos", 2_834))
    }

    @Test
    fun `lo apartado en una cuenta no es libre y no puede pasar de su saldo`() {
        fun free(reserved: Long) = Freedom.compute(listOf(bank.copy(reservedCents = reserved)), emptyList(), emptyList(), emptyMap(), today, now, zone)
        assertEquals(50_000L, free(0).freeCents)
        assertEquals(30_000L, free(20_000).freeCents)
        assertEquals("Apartado en Banco", free(20_000).lines.single().label)
        assertEquals(0L, free(80_000).freeCents)
    }

    @Test
    fun `lo que viene junta pagos fijos tarjeta y deudas en orden de fecha`() {
        val bills = listOf(
            BillEntity(id = 1, name = "Celular", amountCents = 4_990, dueDay = 10),
            BillEntity(id = 2, name = "TeleStream", amountCents = 8_500, dueDay = 20, sharedAmong = 3),
            BillEntity(id = 3, name = "Sueldo", amountCents = 250_000, dueDay = 30, income = true),
        )
        val charge = TransactionEntity(amountCents = 30_000, type = TxType.EXPENSE, occurredAt = Dates.noon(LocalDate.of(2026, 12, 1), zone), accountId = card.id)
        val list = Upcoming.within(accounts, listOf(charge), bills, emptyMap(), today, now, zone = zone)
        assertEquals(
            listOf("Celular" to 4_990L, "TeleStream" to 2_833L, "Tarjeta" to 30_000L, "Celular" to 4_990L, "Luis Ramos" to 10_000L),
            list.map { it.label to it.cents },
        )
        assertTrue(list.first().overdue)
        assertEquals(LocalDate.of(2027, 1, 5), list[2].date)
        assertEquals(LocalDate.of(2027, 1, 10), list[3].date)
        assertNull(list.last().date)
    }
}
