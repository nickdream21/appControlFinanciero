package app.controlfinanciero.domain

import app.controlfinanciero.capture.CaptureProblem
import app.controlfinanciero.core.Dates
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.BillEntity
import app.controlfinanciero.data.db.GoalEntity
import app.controlfinanciero.data.db.BudgetEntity
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class AdviceKind { PAY, AVOID, DO }

/** Pantalla donde se resuelve un consejo. */
enum class AdviceTarget { BILLS, CARD, BUDGETS, INBOX, SETTINGS, ANALYTICS, TRANSACTIONS, CAPTURE, UNRECOGNIZED, UPDATE, GOALS }

data class Advice(
    val kind: AdviceKind,
    /** Mayor es más urgente. */
    val priority: Int,
    val title: String,
    val detail: String,
    val target: AdviceTarget,
)

data class AdviceInput(
    val today: LocalDate,
    val now: Long,
    val accounts: List<AccountEntity>,
    val categories: List<CategoryEntity>,
    val txs: List<TransactionEntity>,
    val budgets: List<BudgetEntity>,
    val bills: List<BillEntity>,
    val autoBackup: Boolean,
    val lastBackupAt: Long,
    /** Avisos con monto que ninguna regla supo leer. */
    val unrecognizedCount: Int = 0,
    /** El usuario aún no activó la captura automática. */
    val captureOff: Boolean = false,
    val captureProblem: CaptureProblem? = null,
    /** Versión nueva lista para instalar, con su estado o novedades. */
    val updateVersion: String? = null,
    val updateDetail: String = "",
    val zone: ZoneId = Dates.zone(),
    val goals: List<GoalEntity> = emptyList(),
)

/**
 * Consejos sobre qué pagar, qué evitar y qué hacer, calculados con reglas fijas sobre los datos
 * del propio usuario. Lógica pura: nada sale del celular. Son pautas generales de orden, no
 * asesoría financiera.
 */
object Advisor {
    private const val SOLES_50 = 5_000L
    private const val SOLES_5 = 500L

    fun advise(input: AdviceInput): List<Advice> = buildList {
        val parents = CategoryTree.parents(input.categories)
        val month = YearMonth.from(input.today)
        val summary = Ledger.monthSummary(input.txs, month, zone = input.zone, parents = parents)
        val names = input.categories.associate { it.id to it.name }

        bills(input, parents)
        cards(input)
        budgets(input, summary, names, month)
        trend(input, summary, parents, names, month)
        balance(input, summary, month)
        pace(input, parents)
        leaks(input, month)
        goals(input)
        housekeeping(input, summary, names)
        app(input)
    }.sortedByDescending { it.priority }

    private fun MutableList<Advice>.bills(input: AdviceInput, parents: Map<Long, Long>) {
        for (status in Bills.statuses(input.bills, input.txs, parents, input.today, input.zone)) {
            if (status.bill.income) {
                // Un ingreso que ya debió llegar y no está anotado: sin él, "Libre" sale corto.
                if (!status.paid && status.daysLeft <= 0) {
                    add(
                        Advice(
                            AdviceKind.DO, 78,
                            if (status.daysLeft == 0L) "¿Ya te pagaron ${status.bill.name}?" else "¿Ya llegó ${status.bill.name}? Se esperaba el ${status.due.dayOfMonth}",
                            "Si ya entró, regístralo para que tu disponible y lo que puedes gastar por día salgan bien." +
                                (status.bill.amountCents?.let { " Sueles recibir ${Money.format(it)}." }.orEmpty()),
                            AdviceTarget.BILLS,
                        ),
                    )
                }
                continue
            }
            if (status.paid || status.daysLeft > 3) continue
            val amount = status.bill.amountCents?.let { total ->
                if (status.bill.sharedAmong > 1) " Son ${Money.format(total)}; tu parte es ${Money.format(Bills.share(total, status.bill.sharedAmong))}."
                else " Son ${Money.format(total)}."
            }.orEmpty()
            val day = status.due.dayOfMonth
            val (priority, title) = when {
                status.daysLeft < 0 -> 100 to "Paga ${status.bill.name}: venció el $day"
                status.daysLeft == 0L -> 96 to "Paga ${status.bill.name}: vence hoy"
                status.daysLeft == 1L -> 92 to "Paga ${status.bill.name}: vence mañana"
                else -> 88 to "Paga ${status.bill.name}: vence en ${status.daysLeft} días"
            }
            add(
                Advice(
                    AdviceKind.PAY, priority, title,
                    "Aún no registras el pago de este mes.$amount Un servicio vencido puede cortarse o cobrar mora.",
                    AdviceTarget.BILLS,
                ),
            )
        }
    }

    private fun MutableList<Advice>.cards(input: AdviceInput) {
        val cards = input.accounts.filter { it.type == AccountType.CREDIT_CARD && !it.archived }
        for (card in cards) {
            val status = CreditCard.status(card, input.txs, input.today, input.now, input.zone)
            val daysLeft = ChronoUnit.DAYS.between(input.today, status.cycle.dueDate)
            if (status.statementDueCents > 0) {
                val urgent = daysLeft <= 7
                add(
                    Advice(
                        AdviceKind.PAY, if (urgent) 95 else 60,
                        "Paga ${Money.format(status.statementDueCents)} de ${card.name}",
                        "Es lo que falta de tu último estado de cuenta; vence el ${Dates.short(status.cycle.dueDate)}. " +
                            "Pagar el total evita intereses; el mínimo solo evita la mora.",
                        AdviceTarget.CARD,
                    ),
                )
            }
            val schedule = CreditCard.paymentSchedule(card, input.txs, input.today, input.now, zone = input.zone)
            // Sin estado de cuenta pendiente, lo útil es saber cuánto toca en el próximo pago
            // (no el total de la deuda, que incluye cuotas que aún no se cobran).
            val upcoming = schedule.firstOrNull()
            if (status.statementDueCents <= 0 && upcoming != null) {
                add(
                    Advice(
                        AdviceKind.PAY, 42,
                        "${card.name}: te toca pagar ${Money.format(upcoming.second)} el ${Dates.short(upcoming.first)}",
                        "Es lo consumido en este periodo, con lo registrado hasta hoy." +
                            (if (status.futureInstallmentsCents > 0) " Aparte tienes ${Money.format(status.futureInstallmentsCents)} en cuotas que se cobran en los meses siguientes." else ""),
                        AdviceTarget.CARD,
                    ),
                )
            }
            val limit = card.creditLimitCents ?: 0L
            if (limit > 0) {
                // Sobre la deuda de hoy: las cuotas futuras aún no ocupan saldo en el estado de cuenta.
                val used = status.debtCents * 100 / limit
                if (used >= 30) {
                    add(
                        Advice(
                            AdviceKind.AVOID, if (used >= 50) 70 else 45,
                            "Estás usando el $used % de la línea de ${card.name}",
                            if (used >= 50) "Más de la mitad de tu línea está ocupada. Evita compras nuevas con la tarjeta hasta bajar la deuda."
                            else "Conviene mantenerse por debajo del 30 %: deja margen para emergencias y cuida tu historial.",
                            AdviceTarget.CARD,
                        ),
                    )
                }
            }
            // Lo que toca pagar en el próximo vencimiento frente a lo que suele entrar.
            val income = averageIncome(input)
            val next = schedule.firstOrNull()
            if (income > 0 && next != null && next.second * 100 >= income * 40) {
                add(
                    Advice(
                        AdviceKind.AVOID, 50,
                        "El próximo pago de ${card.name} es alto",
                        "El ${Dates.short(next.first)} te tocan ${Money.format(next.second)}, más del 40 % de lo que sueles recibir al mes " +
                            "(${Money.format(income)}). Evita sumar cuotas nuevas.",
                        AdviceTarget.CARD,
                    ),
                )
            }
        }
    }

    private fun MutableList<Advice>.budgets(input: AdviceInput, summary: MonthSummary, names: Map<Long, String>, month: YearMonth) {
        val day = input.today.dayOfMonth
        for (budget in input.budgets) {
            val name = names[budget.categoryId] ?: continue
            val spent = summary.byCategory[budget.categoryId] ?: 0L
            if (budget.limitCents <= 0) continue
            if (spent >= budget.limitCents) {
                add(
                    Advice(
                        AdviceKind.AVOID, 75,
                        "Te pasaste del tope de $name",
                        "Llevas ${Money.format(spent)} de ${Money.format(budget.limitCents)}. Lo que gastes en $name hasta fin de mes sale de otro lado.",
                        AdviceTarget.BUDGETS,
                    ),
                )
            } else if (day >= 5) {
                val projected = spent * month.lengthOfMonth() / day
                if (projected > budget.limitCents) {
                    val perDay = (budget.limitCents - spent) / (month.lengthOfMonth() - day + 1).coerceAtLeast(1)
                    add(
                        Advice(
                            AdviceKind.AVOID, 55,
                            "A este ritmo te pasarás del tope de $name",
                            "Llevas ${Money.format(spent)} de ${Money.format(budget.limitCents)} y vas para ${Money.format(projected)}. " +
                                "Para llegar, quédate en ${Money.format(perDay)} por día.",
                            AdviceTarget.BUDGETS,
                        ),
                    )
                }
            }
        }
    }

    /** La categoría que más se disparó frente al mes pasado. */
    private fun MutableList<Advice>.trend(
        input: AdviceInput,
        summary: MonthSummary,
        parents: Map<Long, Long>,
        names: Map<Long, String>,
        month: YearMonth,
    ) {
        val day = input.today.dayOfMonth
        if (day < 7) return
        val previous = Ledger.monthSummary(input.txs, month.minusMonths(1), zone = input.zone, parents = parents).byCategory
        val worst = summary.byCategory.entries.mapNotNull { (id, spent) ->
            val before = previous[id] ?: 0L
            val projected = spent * month.lengthOfMonth() / day
            if (id == null || before <= 0 || projected - before < SOLES_50 || projected * 2 < before * 3) null else Triple(id, projected, before)
        }.maxByOrNull { it.second - it.third } ?: return
        val name = names[worst.first] ?: return
        add(
            Advice(
                AdviceKind.AVOID, 35,
                "$name viene más alto que el mes pasado",
                "Vas para ${Money.format(worst.second)} y el mes pasado fueron ${Money.format(worst.third)}. Revisa en qué se está yendo.",
                AdviceTarget.ANALYTICS,
            ),
        )
    }

    private fun MutableList<Advice>.balance(input: AdviceInput, summary: MonthSummary, month: YearMonth) {
        // Con ingresos ausentes o mínimos frente a lo gastado, lo más probable es que falte
        // registrarlos: alarmar con "gastas más de lo que entra" sería engañoso.
        if (summary.incomeCents * 2 < summary.expenseCents) {
            if (summary.expenseCents >= SOLES_50) {
                add(
                    Advice(
                        AdviceKind.DO, 33,
                        "Registra tus ingresos de este mes",
                        "Hay ${Money.format(summary.expenseCents)} en gastos y ${Money.format(summary.incomeCents)} en ingresos. " +
                            "Sin tu sueldo y lo que recibes, la app no puede decirte si te alcanza." +
                            if (input.bills.none { it.income }) " Agrega tu sueldo como ingreso fijo y te pregunto cada mes si ya llegó." else "",
                        if (input.bills.none { it.income }) AdviceTarget.BILLS else AdviceTarget.TRANSACTIONS,
                    ),
                )
            }
            return
        }
        val left = summary.incomeCents - summary.expenseCents
        if (left < 0) {
            add(
                Advice(
                    AdviceKind.AVOID, 65,
                    "Este mes gastas más de lo que entra",
                    "Entraron ${Money.format(summary.incomeCents)} y salieron ${Money.format(summary.expenseCents)}. " +
                        "La diferencia (${Money.format(-left)}) sale de ahorros o se vuelve deuda: frena lo que no sea necesario.",
                    AdviceTarget.ANALYTICS,
                ),
            )
        } else if (left > 0 && input.today.dayOfMonth >= month.lengthOfMonth() - 5) {
            add(
                Advice(
                    AdviceKind.DO, 15,
                    "Te están sobrando ${Money.format(left)} este mes",
                    "Aparta una parte antes de que se diluya: primero para adelantar deuda de tarjeta, luego guárdala en una meta.",
                    AdviceTarget.GOALS,
                ),
            )
        }
    }

    /** Avisa antes de que falte: si al ritmo de la última semana lo libre no llega al próximo ingreso. */
    private fun MutableList<Advice>.pace(input: AdviceInput, parents: Map<Long, Long>) {
        val freedom = Freedom.compute(
            input.accounts, input.txs, input.bills, parents, input.today, input.now, input.zone,
            goalsCents = input.goals.sumOf { it.savedCents },
        )
        val until = if (freedom.untilIsIncome) "tu próximo ingreso" else "fin de mes"
        if (freedom.freeCents <= 0) {
            // Solo vale avisar si hay plata y aun así no alcanza; sin cuentas no hay nada que decir.
            if (freedom.freeCents < 0) {
                add(
                    Advice(
                        AdviceKind.AVOID, 74,
                        "Lo comprometido supera lo que tienes por ${Money.format(-freedom.freeCents)}",
                        "Entre pagos fijos, tarjeta y lo apartado ya está repartido más de lo que hay en tus cuentas hasta $until. " +
                            "Evita gastos nuevos y revisa qué pago se puede mover.",
                        AdviceTarget.BILLS,
                    ),
                )
            }
            return
        }
        val pace = Insights.pace(freedom, input.accounts, input.txs, input.bills, parents, input.today, input.zone) ?: return
        val whenOut = when (ChronoUnit.DAYS.between(input.today, pace.runsOut)) {
            0L -> "hoy"
            1L -> "mañana"
            else -> "el ${Dates.short(pace.runsOut)}"
        }
        // Con muy poco libre, un tope por día de céntimos no sirve: se dice lo que hay.
        val advice = if (freedom.perDayCents < SOLES_5) {
            "Deja solo lo imprescindible hasta $until."
        } else {
            "Para llegar, gasta como máximo ${Money.format(freedom.perDayCents)} por día."
        }
        add(
            Advice(
                AdviceKind.AVOID, 72,
                "A este ritmo lo libre se acaba $whenOut",
                "Esta semana gastaste ${Money.format(pace.perDayCents)} por día y te quedan ${Money.format(freedom.freeCents)} libres: " +
                    "se acabarían ${pace.daysShort} días antes de $until. $advice",
                AdviceTarget.TRANSACTIONS,
            ),
        )
    }

    private fun MutableList<Advice>.leaks(input: AdviceInput, month: YearMonth) {
        val leaks = Insights.leaks(input.txs, input.categories, month, input.zone)
        if (leaks.cents < SOLES_50) return
        val top = leaks.top.first()
        add(
            Advice(
                AdviceKind.AVOID, 28,
                "Gastos hormiga: ${Money.format(leaks.cents)} este mes",
                "${leaks.count} compras pequeñas que se repiten; la mayor es ${top.label} (${top.count} veces, ${Money.format(top.cents)}). " +
                    "Si cada mes es igual, en un año son ${Money.format(leaks.yearCents)}.",
                AdviceTarget.ANALYTICS,
            ),
        )
    }

    private fun MutableList<Advice>.goals(input: AdviceInput) {
        // Con una meta alcanza un recordatorio: la que vence primero y aún no se cumple.
        val (goal, plan) = input.goals.map { it to Insights.goalPlan(it, input.today) }
            .filter { it.second.perMonthCents != null && !it.second.overdue }
            .minByOrNull { it.first.dueEpochDay ?: Long.MAX_VALUE } ?: return
        if (input.today.dayOfMonth > 7) return
        add(
            Advice(
                AdviceKind.DO, 18,
                "Guarda ${Money.format(plan.perMonthCents ?: 0)} para ${goal.name}",
                "Te faltan ${Money.format(plan.remainingCents)} y quedan ${plan.monthsLeft} meses. Apártalo a inicio de mes, antes de gastarlo.",
                AdviceTarget.GOALS,
            ),
        )
    }

    private fun MutableList<Advice>.housekeeping(input: AdviceInput, summary: MonthSummary, names: Map<Long, String>) {
        val pending = input.txs.count { it.status == TxStatus.PENDING }
        if (pending > 0) {
            add(
                Advice(
                    AdviceKind.DO, 62,
                    if (pending == 1) "Revisa 1 movimiento detectado" else "Revisa $pending movimientos detectados",
                    "Mientras no los confirmes no cuentan en tus totales ni en tus presupuestos.",
                    AdviceTarget.INBOX,
                ),
            )
        }
        val uncategorized = summary.byCategory[null] ?: 0L
        if (uncategorized >= SOLES_50 && summary.expenseCents > 0 && uncategorized * 100 >= summary.expenseCents * 20) {
            add(
                Advice(
                    AdviceKind.DO, 30,
                    "Ponle categoría a ${Money.format(uncategorized)} de gastos",
                    "Es el ${uncategorized * 100 / summary.expenseCents} % de lo gastado este mes. Sin categoría no se puede saber en qué se va.",
                    AdviceTarget.TRANSACTIONS,
                ),
            )
        }
        if (!input.autoBackup) {
            add(
                Advice(
                    AdviceKind.DO, 58,
                    "Activa el respaldo automático",
                    "Tus datos viven solo en este celular. Si se pierde o se malogra sin una copia, no se pueden recuperar.",
                    AdviceTarget.SETTINGS,
                ),
            )
        } else {
            val days = ChronoUnit.DAYS.between(Dates.toDate(input.lastBackupAt, input.zone), input.today)
            if (input.lastBackupAt == 0L || days >= 3) {
                add(
                    Advice(
                        AdviceKind.DO, 80,
                        "Tu respaldo automático no se está haciendo",
                        if (input.lastBackupAt == 0L) "Todavía no existe la primera copia. Revisa la carpeta elegida en Ajustes."
                        else "La última copia es de hace $days días. Revisa la carpeta elegida en Ajustes.",
                        AdviceTarget.SETTINGS,
                    ),
                )
            }
        }
        if (input.budgets.isEmpty()) {
            val top = summary.byCategory.entries.filter { it.key != null && it.value >= SOLES_50 }.maxByOrNull { it.value }
            val name = top?.key?.let(names::get)
            if (top != null && name != null) {
                add(
                    Advice(
                        AdviceKind.DO, 25,
                        "Ponle un tope a $name",
                        "Es en lo que más gastas este mes (${Money.format(top.value)}). Con un tope, la app te avisa al 80 % y al pasarte.",
                        AdviceTarget.BUDGETS,
                    ),
                )
            }
        }
        val fixed = Recurring.detect(input.txs, input.today, input.zone).sumOf { it.cents } +
            input.bills.filter { !it.income }.sumOf { Bills.share(it) ?: 0L }
        val income = averageIncome(input)
        if (fixed > 0 && income > 0 && fixed * 100 >= income * 50) {
            add(
                Advice(
                    AdviceKind.DO, 28,
                    "Tus gastos fijos se llevan el ${fixed * 100 / income} % de lo que recibes",
                    "Suman ${Money.format(fixed)} al mes entre pagos fijos y cobros que se repiten. Revisa si hay alguno que ya no uses.",
                    AdviceTarget.BILLS,
                ),
            )
        }
    }

    /** Lo que la propia app necesita para seguir funcionando bien. */
    private fun MutableList<Advice>.app(input: AdviceInput) {
        input.captureProblem?.let { add(Advice(AdviceKind.DO, 90, it.title, it.detail, AdviceTarget.CAPTURE)) }
        input.updateVersion?.let {
            add(Advice(AdviceKind.DO, 85, "Actualiza a la versión $it", input.updateDetail, AdviceTarget.UPDATE))
        }
        if (input.captureOff) {
            add(
                Advice(
                    AdviceKind.DO, 40, "Activa la captura automática",
                    "Registra solo tus yapeos, plines y consumos, sin que tengas que anotarlos.",
                    AdviceTarget.CAPTURE,
                ),
            )
        }
        if (input.unrecognizedCount > 0) {
            add(
                Advice(
                    AdviceKind.DO, 38,
                    if (input.unrecognizedCount == 1) "1 aviso que no supe leer" else "${input.unrecognizedCount} avisos que no supe leer",
                    "Traen un monto, pero ninguna regla los reconoce. Revísalos para no perder ese movimiento.",
                    AdviceTarget.UNRECOGNIZED,
                ),
            )
        }
    }

    /** Promedio de ingresos de los últimos tres meses completos que tuvieron alguno. */
    private fun averageIncome(input: AdviceInput): Long {
        val month = YearMonth.from(input.today)
        val incomes = (1L..3L).map { Ledger.monthSummary(input.txs, month.minusMonths(it), TxType.INCOME, input.zone).incomeCents }.filter { it > 0 }
        // Sin historial todavía, vale lo que el usuario dijo que recibe cada mes.
        return if (incomes.isEmpty()) input.bills.filter { it.income }.sumOf { it.amountCents ?: 0L } else incomes.sum() / incomes.size
    }
}
