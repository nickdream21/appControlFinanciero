package app.controlfinanciero

import app.controlfinanciero.capture.StatementParser
import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.CreditCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StatementParserTest {
    private val today = LocalDate.of(2026, 12, 12)

    /** Filas como quedan de una captura real de "No facturados" (comercios cambiados). */
    private val capture = """
        CMR Digital
        Utilizado Disponible
        S/ 2,928.90 S/ 1,071.10
        No facturados Facturados Rechazados
        Próxima facturación 24/12/2026
        Pendientes de confirmación
        Compra Pollos Don Tito E. I. R. L S/ 48.41
        Pendiente
        Compra En Cuotas S/ 1,924.81
        Pasarela*servicios Y Mas Pendiente
        Ayer
        Pago Tarjeta -S/ 286.13
        Jueves 10 de diciembre
        MERCADO Mercado S/ 23.20
        Cuota 1/1
        Martes 08 de diciembre
        Compra Tienda Azul S/ 482.00
        Cuota 2/6
        Sábado 28 de noviembre
        Compra Internacional Nube S/ 20.62
        Nube Plus 05m 65 Cuota 1/1
        No hay más movimientos
    """.trimIndent()

    @Test fun readsPurchasesWithDatesAndSkipsPaymentsAndTotals() {
        val statement = StatementParser.parse(capture, today)
        assertEquals(listOf(4841L, 192481L, 2320L, 48200L, 2062L), statement.items.map { it.cents })
        assertEquals(1, statement.paymentsSkipped)
        assertEquals("Pollos Don Tito E. I. R. L", statement.items[0].merchant)
        assertTrue(statement.items[0].pending)
        assertEquals(today, statement.items[0].date)
        assertEquals("Pasarela*servicios Y Mas", statement.items[1].merchant)
        assertEquals(LocalDate.of(2026, 12, 10), statement.items[2].date)
        assertEquals("Mercado", statement.items[2].merchant)
        assertEquals(2 to 6, statement.items[3].installmentNumber to statement.items[3].installments)
        assertEquals("Nube Plus 05m 65", statement.items[4].merchant)
        assertEquals(LocalDate.of(2026, 11, 28), statement.items[4].date)
    }

    @Test fun decemberHeaderSeenInJanuaryBelongsToLastYear() {
        val text = "No facturados\nMartes 29 de diciembre\nTienda S/ 10.00\nBodega S/ 5.00"
        assertEquals(LocalDate.of(2026, 12, 29), StatementParser.parse(text, LocalDate.of(2027, 1, 3)).items.first().date)
    }

    @Test fun aSingleReceiptIsNotAStatement() {
        assertTrue(StatementParser.parse("¡Yapeaste!\nS/ 25\nMaria Lopez", today).items.isEmpty())
    }

    @Test fun paymentScheduleSplitsByBillingCycle() {
        val card = AccountEntity(id = 7, name = "Tarjeta", type = AccountType.CREDIT_CARD, closingDay = 24, dueDay = 20)
        fun charge(date: LocalDate, cents: Long) =
            TransactionEntity(amountCents = cents, type = TxType.EXPENSE, occurredAt = Dates.noon(date), accountId = 7)
        val txs = listOf(
            charge(LocalDate.of(2026, 11, 27), 100409),
            charge(LocalDate.of(2026, 12, 12), 96241),
            charge(LocalDate.of(2027, 1, 12), 96240),
        )
        assertEquals(
            listOf(LocalDate.of(2027, 1, 20) to 196650L, LocalDate.of(2027, 2, 20) to 96240L),
            CreditCard.paymentSchedule(card, txs, today, Dates.noon(today) + 1),
        )
    }
}
