package app.controlfinanciero

import app.controlfinanciero.core.Money
import app.controlfinanciero.core.normalizedKey
import app.controlfinanciero.data.backup.BackupCrypto
import app.controlfinanciero.data.backup.BackupException
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.CreditCard
import app.controlfinanciero.domain.Installments
import app.controlfinanciero.domain.Ledger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class MoneyTest {
    @Test fun formats() {
        assertEquals("S/ 0.00", Money.format(0))
        assertEquals("S/ 1,234.50", Money.format(123450))
        assertEquals("-S/ 12.05", Money.format(-1205))
        assertEquals("+S/ 1,000,000.00", Money.format(100000000, showPlus = true))
        assertEquals("S/ 1,235", Money.formatRounded(123450))
    }

    @Test fun parses() {
        assertEquals(2000L, Money.parse("20"))
        assertEquals(2050L, Money.parse("20.5"))
        assertEquals(2050L, Money.parse("20.50"))
        assertEquals(123450L, Money.parse("1,234.50"))
        assertEquals(123450L, Money.parse("1.234,50"))
        assertEquals(150000L, Money.parse("1,500"))
        assertEquals(150000L, Money.parse("1.500"))
        assertEquals(4590L, Money.parse("45.90."))
        assertEquals(123456700L, Money.parse("1,234,567"))
    }

    @Test fun rejectsGarbage() {
        assertNull(Money.parse(""))
        assertNull(Money.parse("abc"))
        assertNull(Money.parse(".50"))
        assertNull(Money.parse("12a"))
    }

    @Test fun normalizesKeys() {
        assertEquals("te envio un pago", "  Te  ENVIÓ un pago ".normalizedKey())
    }
}

class InstallmentsTest {
    @Test fun splitsExactly() {
        val schedule = Installments.schedule(100000, 3, LocalDate.of(2026, 1, 31))
        assertEquals(listOf(33334L, 33333L, 33333L), schedule.map { it.second })
        assertEquals(100000L, schedule.sumOf { it.second })
        // 31 de enero + 1 mes cae en fin de febrero.
        assertEquals(LocalDate.of(2026, 2, 28), schedule[1].first)
        assertEquals(LocalDate.of(2026, 3, 31), schedule[2].first)
    }

    @Test fun singleInstallment() {
        assertEquals(listOf(LocalDate.of(2026, 5, 1) to 999L), Installments.schedule(999, 1, LocalDate.of(2026, 5, 1)))
    }
}

class CreditCardTest {
    private val zone = ZoneId.of("America/Lima")
    private fun at(date: LocalDate) = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun cycleBeforeClosing() {
        val cycle = CreditCard.cycle(LocalDate.of(2026, 12, 5), closingDay = 10, dueDay = 5)
        assertEquals(LocalDate.of(2026, 11, 10), cycle.lastClosing)
        assertEquals(LocalDate.of(2026, 11, 11), cycle.start)
        assertEquals(LocalDate.of(2026, 12, 10), cycle.nextClosing)
        assertEquals(LocalDate.of(2026, 12, 5), cycle.dueDate)
    }

    @Test fun cycleAfterClosing() {
        val cycle = CreditCard.cycle(LocalDate.of(2026, 12, 12), closingDay = 10, dueDay = 5)
        assertEquals(LocalDate.of(2026, 12, 10), cycle.lastClosing)
        assertEquals(LocalDate.of(2027, 1, 10), cycle.nextClosing)
        assertEquals(LocalDate.of(2027, 1, 5), cycle.dueDate)
    }

    @Test fun cycleOnClosingDayAndShortMonths() {
        val onClosing = CreditCard.cycle(LocalDate.of(2026, 12, 10), closingDay = 10, dueDay = 25)
        assertEquals(LocalDate.of(2026, 12, 10), onClosing.nextClosing)
        assertEquals(LocalDate.of(2026, 11, 25), onClosing.dueDate)

        val february = CreditCard.cycle(LocalDate.of(2026, 2, 20), closingDay = 31, dueDay = 15)
        assertEquals(LocalDate.of(2026, 1, 31), february.lastClosing)
        assertEquals(LocalDate.of(2026, 2, 28), february.nextClosing)
        assertEquals(LocalDate.of(2026, 2, 15), february.dueDate)
    }

    @Test fun statusSeparatesStatementCurrentCycleAndFuture() {
        val card = AccountEntity(
            id = 1, name = "Visa", type = AccountType.CREDIT_CARD,
            creditLimitCents = 500000, closingDay = 10, dueDay = 5,
        )
        val today = LocalDate.of(2026, 12, 12)
        fun expense(date: LocalDate, cents: Long, plan: Long? = null) =
            TransactionEntity(amountCents = cents, type = TxType.EXPENSE, occurredAt = at(date), accountId = 1, installmentPlanId = plan)

        val txs = listOf(
            expense(LocalDate.of(2026, 11, 20), 30000),                 // facturado en el cierre del 10 dic
            expense(LocalDate.of(2026, 12, 1), 20000),                  // facturado
            expense(LocalDate.of(2026, 12, 11), 5000),                  // periodo en curso
            expense(LocalDate.of(2027, 1, 11), 10000, plan = 9),        // cuota futura
            expense(LocalDate.of(2027, 2, 11), 10000, plan = 9),        // cuota futura
            TransactionEntity(                                           // pago parcial después del cierre
                amountCents = 15000, type = TxType.TRANSFER, occurredAt = at(LocalDate.of(2026, 12, 11)),
                accountId = 2, toAccountId = 1,
            ),
            expense(LocalDate.of(2026, 12, 11), 99999).copy(status = TxStatus.PENDING), // sin confirmar: no cuenta
        )
        val status = CreditCard.status(card, txs, today, at(today), zone)

        assertEquals(40000L, status.debtCents)             // 300 + 200 + 50 - 150
        assertEquals(5000L, status.currentCycleCents)
        assertEquals(35000L, status.statementDueCents)     // 500 facturado - 150 pagado
        assertEquals(20000L, status.futureInstallmentsCents)
        assertEquals(440000L, status.availableCents)       // 5000 - 400 - 200

        // Con la cuota real del banco (100 en vez de 80 de capital), los intereses de las cuotas
        // sin facturar no restan de la línea: el banco solo cuenta el capital.
        val plan = app.controlfinanciero.data.db.InstallmentPlanEntity(
            id = 9, accountId = 1, description = "Compra", totalCents = 16000, installments = 2,
            firstChargeEpochDay = LocalDate.of(2027, 1, 11).toEpochDay(), installmentCents = 10000,
        )
        assertEquals(444000L, CreditCard.status(card, txs, today, at(today), zone, listOf(plan)).availableCents)

        val projection = CreditCard.projection(1, txs, at(today), months = 3, zone = zone)
        assertEquals(
            listOf(YearMonth.of(2026, 12) to 0L, YearMonth.of(2027, 1) to 10000L, YearMonth.of(2027, 2) to 10000L),
            projection,
        )
    }
}

class LedgerTest {
    private val zone = ZoneId.of("America/Lima")
    private fun at(date: LocalDate) = date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun balancesAndMonthSummary() {
        val bank = AccountEntity(id = 1, name = "Banco", type = AccountType.BANK, initialBalanceCents = 100000)
        val card = AccountEntity(id = 2, name = "Visa", type = AccountType.CREDIT_CARD)
        val december = LocalDate.of(2026, 12, 5)
        val txs = listOf(
            TransactionEntity(amountCents = 250000, type = TxType.INCOME, occurredAt = at(december), accountId = 1, categoryId = 10),
            TransactionEntity(amountCents = 4000, type = TxType.EXPENSE, occurredAt = at(december), accountId = 1, categoryId = 20),
            TransactionEntity(amountCents = 6000, type = TxType.EXPENSE, occurredAt = at(december), accountId = 2, categoryId = 20),
            TransactionEntity(amountCents = 1000, type = TxType.EXPENSE, occurredAt = at(december), accountId = 2),
            TransactionEntity(amountCents = 5000, type = TxType.TRANSFER, occurredAt = at(december), accountId = 1, toAccountId = 2),
            TransactionEntity(amountCents = 7777, type = TxType.EXPENSE, occurredAt = at(LocalDate.of(2026, 11, 30)), accountId = 1),
            TransactionEntity(amountCents = 8888, type = TxType.EXPENSE, occurredAt = at(december), accountId = 1, status = TxStatus.PENDING),
        )

        val balances = Ledger.balances(listOf(bank, card), txs, at(LocalDate.of(2026, 12, 31)))
        assertEquals(100000L + 250000 - 4000 - 5000 - 7777, balances[1])
        assertEquals(-6000L - 1000 + 5000, balances[2])

        val summary = Ledger.monthSummary(txs, YearMonth.of(2026, 12), TxType.EXPENSE, zone)
        assertEquals(250000L, summary.incomeCents)
        assertEquals(11000L, summary.expenseCents)   // el pago de tarjeta no es gasto
        assertEquals(mapOf<Long?, Long>(20L to 10000L, null to 1000L), summary.byCategory)

        val breakdown = Ledger.categoryBreakdown(summary, emptyList())
        assertEquals(listOf(10000L, 1000L), breakdown.map { it.cents })
        assertEquals(1f, breakdown.sumOf { it.fraction.toDouble() }.toFloat(), 0.0001f)
    }
}

class BackupCryptoTest {
    @Test fun roundTrip() {
        val plain = "{\"hola\":\"mundo\"}".toByteArray()
        val blob = BackupCrypto.encrypt(plain, "clave-segura".toCharArray())
        assertArrayEquals(plain, BackupCrypto.decrypt(blob, "clave-segura".toCharArray()))
    }

    @Test fun wrongPasswordAndForeignFilesAreRejected() {
        val blob = BackupCrypto.encrypt("datos".toByteArray(), "una".toCharArray())
        assertThrows(BackupException::class.java) { BackupCrypto.decrypt(blob, "otra".toCharArray()) }
        assertThrows(BackupException::class.java) { BackupCrypto.decrypt("no soy un backup".toByteArray(), "una".toCharArray()) }
    }

    @Test
    fun `cuadrar saldo ajusta el saldo de partida sin tocar los movimientos`() {
        // La app muestra 39.59 con saldo de partida 500.00 y el banco dice 21.60.
        val initial = app.controlfinanciero.domain.Ledger.initialToMatch(50_000, 3_959, 2_160)
        assertEquals(48_201L, initial)
        // Una tarjeta: muestra deuda de 1,918.09 (negativo) y la real es 1,818.09.
        assertEquals(10_000L, app.controlfinanciero.domain.Ledger.initialToMatch(0, -191_809, -181_809))
    }
}
