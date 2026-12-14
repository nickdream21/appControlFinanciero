package app.controlfinanciero

import app.controlfinanciero.core.Dates
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.data.db.GoalEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.AdviceInput
import app.controlfinanciero.domain.AdviceTarget
import app.controlfinanciero.domain.Advisor
import app.controlfinanciero.domain.Freedom
import app.controlfinanciero.domain.Insights
import app.controlfinanciero.domain.Ledger
import app.controlfinanciero.domain.MonthClose
import app.controlfinanciero.domain.ReportStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class InsightsTest {
    private val zone = ZoneId.of("America/Lima")
    private val today = LocalDate.of(2026, 12, 14)
    private val now = Dates.noon(today, zone) + 3_600_000
    private val month = YearMonth.of(2026, 12)

    private val bank = AccountEntity(id = 1, name = "Cuenta", type = AccountType.BANK, initialBalanceCents = 100_000)
    private val card = AccountEntity(id = 2, name = "Tarjeta", type = AccountType.CREDIT_CARD, closingDay = 10, dueDay = 5)
    private val food = CategoryEntity(id = 1, name = "Comida", kind = CategoryKind.EXPENSE, icon = "food", color = 0)
    private val services = CategoryEntity(id = 2, name = "Servicios", kind = CategoryKind.EXPENSE, icon = "bolt", color = 0)

    private fun spent(
        day: Int,
        cents: Long,
        merchant: String? = null,
        category: Long? = 1,
        account: Long = 1,
        month: Int = 12,
        status: TxStatus = TxStatus.CONFIRMED,
    ) = TransactionEntity(
        amountCents = cents, type = TxType.EXPENSE, occurredAt = Dates.noon(LocalDate.of(2026, month, day), zone),
        accountId = account, categoryId = category, merchant = merchant, status = status,
    )

    // Gastos hormiga

    @Test
    fun `los gastos hormiga son compras pequenas que se repiten`() {
        val txs = listOf(
            spent(1, 600, "Bodega Sol"), spent(3, 750, "BODEGA SOL"), spent(5, 500, "Bodega Sol"), spent(9, 900, "bodega sol"),
            // Dos veces no es costumbre todavía.
            spent(2, 1_000, "Kiosko"), spent(4, 1_000, "Kiosko"),
            // Sin comercio se agrupan por categoría.
            spent(2, 300), spent(6, 300), spent(8, 400),
            // Grande, de otro mes y sin confirmar: no cuentan.
            spent(7, 9_000, "Bodega Sol"), spent(20, 500, "Bodega Sol", month = 11), spent(10, 500, "Bodega Sol", status = TxStatus.PENDING),
        )
        val leaks = Insights.leaks(txs, listOf(food), month, zone)

        assertEquals(listOf("Bodega Sol" to 4, "Comida" to 3), leaks.top.map { it.label to it.count })
        assertEquals(2_750L + 1_000L, leaks.cents)
        assertEquals(7, leaks.count)
        assertEquals(45_000L, leaks.yearCents)
    }

    @Test
    fun `sin compras repetidas no hay gastos hormiga`() {
        val leaks = Insights.leaks(listOf(spent(1, 500, "A"), spent(2, 500, "B")), listOf(food), month, zone)
        assertEquals(0L, leaks.cents)
        assertTrue(leaks.top.isEmpty())
    }

    // Ritmo

    private fun freedomWith(txs: List<TransactionEntity>, bills: List<BillEntity> = emptyList()) =
        Freedom.compute(listOf(bank, card), txs, bills, emptyMap(), today, now, zone)

    @Test
    fun `avisa cuando al ritmo de la semana lo libre no llega a fin de mes`() {
        // S/ 70 por día durante la última semana; quedan S/ 510 para 18 días.
        val txs = (8..14).map { spent(it, 7_000) }
        val freedom = freedomWith(txs)
        assertEquals(51_000L, freedom.freeCents)

        val pace = Insights.pace(freedom, listOf(bank, card), txs, emptyList(), emptyMap(), today, zone)
        assertNotNull(pace)
        assertEquals(7_000L, pace!!.perDayCents)
        assertEquals(LocalDate.of(2026, 12, 21), pace.runsOut)
        assertEquals(11L, pace.daysShort)
    }

    @Test
    fun `no avisa si alcanza, si hay pocos gastos o si salieron de la tarjeta`() {
        val calm = (8..14).map { spent(it, 1_000) }
        assertNull(Insights.pace(freedomWith(calm), listOf(bank, card), calm, emptyList(), emptyMap(), today, zone))

        val few = listOf(spent(13, 30_000), spent(14, 30_000))
        assertNull(Insights.pace(freedomWith(few), listOf(bank, card), few, emptyList(), emptyMap(), today, zone))

        val onCard = (8..14).map { spent(it, 7_000, account = 2) }
        assertNull(Insights.pace(freedomWith(onCard), listOf(bank, card), onCard, emptyList(), emptyMap(), today, zone))
    }

    @Test
    fun `los pagos fijos no cuentan para el ritmo`() {
        val bill = BillEntity(id = 1, name = "Luz", amountCents = 20_000, dueDay = 12, categoryId = 2, paidMonth = "2026-12")
        val txs = listOf(spent(12, 20_000, category = 2), spent(13, 20_000, category = 2), spent(14, 20_000, category = 2))
        assertNull(Insights.pace(freedomWith(txs, listOf(bill)), listOf(bank, card), txs, listOf(bill), emptyMap(), today, zone))
    }

    // Simulador de cuotas

    @Test
    fun `sin intereses la cuota es la division y no se paga de mas`() {
        val quote = Insights.installments(120_000, 12, 0.0)
        assertEquals(10_000L, quote.monthlyCents)
        assertEquals(120_000L, quote.totalCents)
        assertEquals(0L, quote.interestCents)
        // Si no divide exacto, la cuota se redondea hacia arriba.
        assertEquals(3_334L, Insights.installments(10_000, 3, 0.0).monthlyCents)
    }

    @Test
    fun `con tasa anual la cuota incluye intereses`() {
        // S/ 1,200 en 12 cuotas con TEA 60 %: tasa mensual 3.994 %, cuota 1200 × 0.039944 / (1 − 1/1.6) = S/ 127.82.
        val quote = Insights.installments(120_000, 12, 60.0)
        assertEquals(12_782L, quote.monthlyCents)
        assertEquals(153_384L, quote.totalCents)
        assertEquals(33_384L, quote.interestCents)
    }

    // Metas

    @Test
    fun `una meta con fecha dice cuanto guardar cada mes`() {
        val goal = GoalEntity(id = 1, name = "Viaje", targetCents = 300_000, savedCents = 60_000, dueEpochDay = LocalDate.of(2027, 5, 31).toEpochDay())
        val plan = Insights.goalPlan(goal, today)
        assertEquals(240_000L, plan.remainingCents)
        assertEquals(0.2f, plan.fraction, 0.0001f)
        // De diciembre a mayo, contando ambos: 6 meses.
        assertEquals(6, plan.monthsLeft)
        assertEquals(40_000L, plan.perMonthCents)
        assertFalse(plan.overdue)
    }

    @Test
    fun `una meta sin fecha, cumplida o vencida`() {
        val open = Insights.goalPlan(GoalEntity(name = "Fondo", targetCents = 100_000, savedCents = 10_000), today)
        assertNull(open.monthsLeft)
        assertNull(open.perMonthCents)

        val done = Insights.goalPlan(GoalEntity(name = "Fondo", targetCents = 100_000, savedCents = 150_000, dueEpochDay = today.plusDays(40).toEpochDay()), today)
        assertEquals(0L, done.remainingCents)
        assertEquals(1f, done.fraction, 0f)
        assertNull(done.perMonthCents)

        val late = Insights.goalPlan(GoalEntity(name = "Laptop", targetCents = 100_000, dueEpochDay = today.minusDays(3).toEpochDay()), today)
        assertTrue(late.overdue)
    }

    @Test
    fun `lo guardado para metas no cuenta como libre`() {
        val free = Freedom.compute(listOf(bank), emptyList(), emptyList(), emptyMap(), today, now, zone, goalsCents = 30_000)
        assertEquals(100_000L, free.availableCents)
        assertEquals(70_000L, free.freeCents)
        assertEquals(listOf("Guardado para tus metas"), free.lines.map { it.label })
    }

    // Consejos

    private fun advise(txs: List<TransactionEntity>, goals: List<GoalEntity> = emptyList(), on: LocalDate = today) = Advisor.advise(
        AdviceInput(
            today = on, now = Dates.noon(on, zone) + 3_600_000, accounts = listOf(bank, card), categories = listOf(food, services),
            txs = txs, budgets = emptyList(), bills = emptyList(), goals = goals, autoBackup = true, lastBackupAt = now, zone = zone,
        ),
    )

    @Test
    fun `el consejo de ritmo dice cuando se acaba lo libre`() {
        val advice = advise((8..14).map { spent(it, 7_000) })
        val pace = advice.single { it.title.startsWith("A este ritmo") }
        assertEquals("A este ritmo lo libre se acaba el 21 dic", pace.title)
        assertTrue(pace.detail, "S/ 70.00 por día" in pace.detail && "11 días antes de fin de mes" in pace.detail)
        assertEquals(AdviceTarget.TRANSACTIONS, pace.target)
    }

    @Test
    fun `el consejo de gastos hormiga aparece desde cincuenta soles`() {
        val small = (1..5).map { spent(it, 900, "Bodega Sol") }
        assertTrue(advise(small).none { it.title.startsWith("Gastos hormiga") })

        val many = (1..6).map { spent(it, 1_000, "Bodega Sol") }
        val leak = advise(many).single { it.title.startsWith("Gastos hormiga") }
        assertEquals("Gastos hormiga: S/ 60.00 este mes", leak.title)
        assertTrue(leak.detail, "Bodega Sol (6 veces" in leak.detail && "S/ 720.00" in leak.detail)
    }

    @Test
    fun `a inicio de mes recuerda guardar para la meta que vence primero`() {
        val goals = listOf(
            GoalEntity(id = 1, name = "Laptop", targetCents = 400_000, dueEpochDay = LocalDate.of(2027, 12, 1).toEpochDay()),
            GoalEntity(id = 2, name = "Viaje", targetCents = 300_000, savedCents = 60_000, dueEpochDay = LocalDate.of(2027, 5, 31).toEpochDay()),
            GoalEntity(id = 3, name = "Fondo", targetCents = 100_000),
        )
        val reminder = advise(emptyList(), goals, on = LocalDate.of(2026, 12, 3)).single { it.target == AdviceTarget.GOALS }
        assertEquals("Guarda S/ 400.00 para Viaje", reminder.title)
        // Pasada la primera semana ya no insiste.
        assertTrue(advise(emptyList(), goals).none { it.target == AdviceTarget.GOALS })
    }

    // Cierre de mes

    @Test
    fun `el cierre resume el mes y como termino`() {
        val person = AccountEntity(id = 3, name = "Ana", type = AccountType.PERSON, initialBalanceCents = 5_000)
        val txs = listOf(
            TransactionEntity(amountCents = 250_000, type = TxType.INCOME, occurredAt = Dates.noon(LocalDate.of(2026, 12, 1), zone), accountId = 1),
            spent(2, 80_000, "Alquiler", category = 2), spent(5, 12_000, "Mercado"), spent(9, 30_000, "Zapatillas", account = 2),
            spent(10, 500, "Bodega Sol"), spent(11, 500, "Bodega Sol"), spent(12, 500, "Bodega Sol"),
            spent(15, 60_000, "Noviembre", month = 11),
            // Enero no entra ni en el resumen ni en los saldos de cierre.
            TransactionEntity(amountCents = 9_000, type = TxType.EXPENSE, occurredAt = Dates.noon(LocalDate.of(2027, 1, 2), zone), accountId = 1),
        )
        val close = MonthClose.build(month, listOf(bank, card, person), listOf(food, services), txs, zone)

        assertEquals(250_000L, close.incomeCents)
        assertEquals(123_500L, close.expenseCents)
        assertEquals(126_500L, close.savedCents)
        assertEquals(60_000L, close.previousExpenseCents)
        // 1,000 + 2,500 - 600 (noviembre) - 800 - 120 - 15 en diciembre.
        assertEquals(100_000L + 250_000 - 60_000 - 80_000 - 12_000 - 1_500, close.moneyCents)
        assertEquals(30_000L, close.cardDebtCents)
        assertEquals(5_000L, close.owedToMeCents)
        assertEquals(0L, close.iOweCents)
        assertEquals(listOf("Servicios" to 80_000L, "Comida" to 43_500L), close.categories)
        assertEquals("Alquiler · 2 dic" to 80_000L, close.biggest.first())
        assertEquals(1_500L, close.leaks.cents)

        val lines = close.lines()
        assertEquals("Cierre de diciembre 2026", lines.first().left)
        assertTrue(lines.any { it.left == "Te quedó" && it.right == "S/ 1,265.00" })
        assertTrue(lines.any { it.style == ReportStyle.NOTE && it.left == "Gastaste S/ 635.00 más que el mes anterior." })
        assertTrue(lines.any { it.left == "Servicios · 64%" && it.right == "S/ 800.00" })
        assertTrue(lines.any { it.left == "Deuda en tarjetas" && it.right == "S/ 300.00" })
        assertTrue(lines.none { it.left == "Debes a otras personas" })
    }

    // Efectivo sin usar

    @Test
    fun `el efectivo que nunca se uso no se ofrece al registrar`() {
        val cash = AccountEntity(id = 7, name = "Efectivo", type = AccountType.CASH)
        assertEquals(setOf(7L), Ledger.unusedCash(listOf(bank, card, cash), listOf(spent(1, 500))))
        // Con saldo de partida, con un movimiento o como destino de una transferencia, sí se usa.
        assertEquals(emptySet<Long>(), Ledger.unusedCash(listOf(bank, cash.copy(initialBalanceCents = 2_000)), emptyList()))
        assertEquals(emptySet<Long>(), Ledger.unusedCash(listOf(bank, cash), listOf(spent(1, 500, account = 7))))
        val withdrawal = TransactionEntity(amountCents = 5_000, type = TxType.TRANSFER, occurredAt = now, accountId = 1, toAccountId = 7)
        assertEquals(emptySet<Long>(), Ledger.unusedCash(listOf(bank, cash), listOf(withdrawal)))
        // Si es la única cuenta con plata, se queda.
        assertEquals(emptySet<Long>(), Ledger.unusedCash(listOf(card, cash), emptyList()))
    }
}
