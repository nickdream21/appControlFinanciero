package app.controlfinanciero

import app.controlfinanciero.capture.MovementParser
import app.controlfinanciero.data.SeedData
import app.controlfinanciero.data.db.ParserRuleEntity
import app.controlfinanciero.data.db.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Los textos de estas pruebas son aproximaciones de los avisos reales. Cuando haya capturas
 * verdaderas de Yape, Plin y el banco, se agregan aquí tal cual llegan.
 */
class MovementParserTest {
    private val rules = SeedData.rules.sortedByDescending { it.priority }

    @Test fun yapeReceived() {
        val parsed = MovementParser.parse("Yape! Juan Perez Q. te envió un pago por S/ 25.50", rules)
        assertNotNull(parsed)
        assertEquals(TxType.INCOME, parsed!!.type)
        assertEquals(2550L, parsed.amountCents)
        assertEquals("Juan Perez Q", parsed.party)
    }

    /** Formato real del aviso de Yape 3.72 al recibir un pago (nombre cambiado). */
    @Test fun yapeReceivedRealNotification() {
        val title = "Confirmación de Pago"
        val body = "Yape! PEREZ QUISPE JUAN CARLOS te envió un pago por S/ 1.00"
        assertEquals(body, MovementParser.notificationText(title, body))
        for (text in listOf(body, "$title. $body")) {
            val parsed = MovementParser.parse(text, rules)!!
            assertEquals(TxType.INCOME, parsed.type)
            assertEquals(100L, parsed.amountCents)
            assertEquals("PEREZ QUISPE JUAN CARLOS", parsed.party)
        }
        assertEquals("Pago recibido S/ 5. De Ana", MovementParser.notificationText("Pago recibido S/ 5", "De Ana"))
    }

    /** Segundo formato real de Yape: sin "Yape!", nombre recortado y código de seguridad. */
    @Test fun yapeReceivedWithSecurityCode() {
        val body = "Carlos Per* te envió un pago por S/ 1. El cód. de seguridad es: 123"
        val parsed = MovementParser.parse(MovementParser.notificationText("Confirmación de Pago", body), rules)!!
        assertEquals(TxType.INCOME, parsed.type)
        assertEquals(100L, parsed.amountCents)
        assertEquals("Carlos Per", parsed.party)
    }

    @Test fun yapeSent() {
        val parsed = MovementParser.parse("Yapeaste S/ 12 a Maria Lopez. Cod. de seguridad 123", rules)!!
        assertEquals(TxType.EXPENSE, parsed.type)
        assertEquals(1200L, parsed.amountCents)
        assertEquals("Maria Lopez", parsed.party)
    }

    @Test fun plin() {
        val received = MovementParser.parse("Te plinearon S/ 80.00. Carlos Ruiz te envió dinero con Plin", rules)!!
        assertEquals(TxType.INCOME, received.type)
        assertEquals(8000L, received.amountCents)

        val sent = MovementParser.parse("Plineaste S/ 1,250.00 a Ana Torres", rules)!!
        assertEquals(TxType.EXPENSE, sent.type)
        assertEquals(125000L, sent.amountCents)
        assertEquals("Ana Torres", sent.party)
    }

    @Test fun cardConsumption() {
        val parsed = MovementParser.parse(
            "BCP: Realizaste un consumo de S/ 45.90 con tu Tarjeta de Crédito Visa en TAMBO 2 LINCE. Mas info en la app.",
            rules,
        )!!
        assertEquals(TxType.EXPENSE, parsed.type)
        assertEquals(4590L, parsed.amountCents)
        assertTrue(parsed.creditCard)
        assertEquals("TAMBO 2 LINCE", parsed.party)
    }

    @Test fun depositsInDifferentWordings() {
        for (text in listOf("Te abonaron S/ 1,500.00 en tu cuenta. Ref 8891", "Abono de S/ 1,500.00 en tu cuenta", "Te depositaron S/ 1,500.00")) {
            val parsed = MovementParser.parse(text, rules)
            assertNotNull(text, parsed)
            assertEquals(TxType.INCOME, parsed!!.type)
            assertEquals(150000L, parsed.amountCents)
        }
    }

    @Test fun debitIsNotFlaggedAsCreditCard() {
        val parsed = MovementParser.parse("Consumo de S/ 10.00 con tu tarjeta de débito en BODEGA", rules)!!
        assertFalse(parsed.creditCard)
    }

    @Test fun unknownTextIsNotRecognized() {
        assertNull(MovementParser.parse("Tu código de verificación es 482913", rules))
        assertNull(MovementParser.parse("Aprovecha: 20% de descuento hasta S/ 50 este fin de semana", rules))
    }

    @Test fun amountDetection() {
        assertTrue(MovementParser.containsAmount("Pago por S/20"))
        assertTrue(MovementParser.containsAmount("Monto: PEN 1,200.00"))
        assertFalse(MovementParser.containsAmount("Hola, ¿a qué hora llegas?"))
        assertEquals(120000L, MovementParser.extractAmount("Monto: PEN 1,200.00"))
        assertEquals(2000L, MovementParser.extractAmount("Pago por S/.20"))
    }

    @Test fun rulesBoundToASourceOnlyApplyThere() {
        val bound = listOf(ParserRuleEntity(name = "Solo banco", keywords = "operacion", direction = TxType.EXPENSE, sourceKey = "banco"))
        assertNull(MovementParser.parse("Operacion por S/ 5.00", bound, sourceKey = "otra"))
        assertNotNull(MovementParser.parse("Operacion por S/ 5.00", bound, sourceKey = "banco"))
    }

    @Test fun disabledRulesAndBrokenPatternsAreSkipped() {
        val disabled = listOf(ParserRuleEntity(name = "x", keywords = "pago", direction = TxType.EXPENSE, enabled = false))
        assertNull(MovementParser.parse("Pago de S/ 5.00", disabled))

        val broken = listOf(ParserRuleEntity(name = "x", keywords = "pago", pattern = "(sin cerrar", direction = TxType.EXPENSE))
        assertEquals(500L, MovementParser.parse("Pago de S/ 5.00", broken)!!.amountCents)
    }

    @Test fun crossSourceDuplicates() {
        val t = 1_000_000_000L
        // Otra fuente registró lo mismo hace un minuto: repetido.
        assertTrue(MovementParser.isCrossSourceDuplicate("sms", t, listOf("com.banco" to t - 60_000)))
        // Misma fuente: son dos pagos reales iguales.
        assertFalse(MovementParser.isCrossSourceDuplicate("com.yape", t, listOf("com.yape" to t - 60_000)))
        // Otra fuente pero fuera de la ventana.
        assertFalse(MovementParser.isCrossSourceDuplicate("sms", t, listOf("com.banco" to t - 10 * 60_000)))
    }

    @Test
    fun `consumo con tarjeta ya anotado no se duplica`() {
        val zone = java.time.ZoneId.of("America/Lima")
        fun at(day: Int, hour: Int) = java.time.LocalDateTime.of(2026, 12, day, hour, 0).atZone(zone).toInstant().toEpochMilli()
        fun charge(id: Long, day: Int, hour: Int) = app.controlfinanciero.data.db.TransactionEntity(
            id = id, amountCents = 4_841, type = app.controlfinanciero.data.db.TxType.EXPENSE, occurredAt = at(day, hour), accountId = 2,
        )
        // Importado del banco con fecha del mismo día (a mediodía) y el aviso llegó en la noche.
        assertEquals(7L, MovementParser.alreadyEntered(at(12, 21), listOf(charge(7, 12, 12)), zone)?.id)
        // El banco lo fechó al día siguiente: sigue siendo el mismo consumo.
        assertEquals(7L, MovementParser.alreadyEntered(at(12, 21), listOf(charge(7, 13, 12)), zone)?.id)
        // Mismo monto pero de hace tres días: es otra compra.
        assertEquals(null, MovementParser.alreadyEntered(at(12, 21), listOf(charge(7, 9, 12)), zone))
        // Entre dos candidatos gana el más cercano.
        assertEquals(8L, MovementParser.alreadyEntered(at(12, 21), listOf(charge(7, 11, 12), charge(8, 12, 20)), zone)?.id)
    }

    @Test
    fun `pago a la propia tarjeta no es un gasto`() {
        val text = MovementParser.notificationText("Pagaste S/ 48,41 a tu CMR 400000******0000 ", " En App el 13/12 09:52 hrs.")
        assertEquals(4_841L, MovementParser.cardPaymentAmount(text))
        assertEquals(5_000L, MovementParser.cardPaymentAmount("Abonaste S/ 50.00 a tu Tarjeta de Crédito"))
        // Pagar en un comercio o a una persona sigue siendo un gasto normal.
        assertEquals(null, MovementParser.cardPaymentAmount("Pagaste S/ 48.41 en BODEGA LA ESQUINA con tu CMR"))
        assertEquals(null, MovementParser.cardPaymentAmount("Pagaste S/ 20.00 a Luis Alban"))
    }

    @Test fun `el borrador de regla toma las palabras fijas del aviso y su sentido`() {
        assertEquals("debito, automatico" to TxType.EXPENSE, MovementParser.suggestRule("Débito automático de TELESTREAM por S/ 85.00"))
        assertEquals("transferencia, recibida" to TxType.INCOME, MovementParser.suggestRule("Transferencia recibida de JUAN PEREZ por S/ 100.00 en tu cuenta"))
        assertEquals("mando" to TxType.EXPENSE, MovementParser.suggestRule("Carlos Ruiz mandó S/ 5"))
        assertEquals("operacion" to TxType.EXPENSE, MovementParser.suggestRule("Operación por S/ 12.00"))
    }

    @Test fun `el aviso por el total de una compra ya anotada en cuotas no se duplica`() {
        val zone = java.time.ZoneId.of("America/Lima")
        val day = java.time.LocalDate.of(2026, 12, 10)
        val posted = app.controlfinanciero.core.Dates.noon(day, zone)
        fun plan(created: java.time.LocalDate, first: java.time.LocalDate) = app.controlfinanciero.data.db.InstallmentPlanEntity(
            id = 1, accountId = 5, description = "Tienda", totalCents = 35_554, installments = 2,
            firstChargeEpochDay = first.toEpochDay(), createdAt = app.controlfinanciero.core.Dates.noon(created, zone),
        )
        // Anotada el mismo día, o al día siguiente del aviso.
        assertNotNull(MovementParser.planAlreadyEntered(posted, listOf(plan(day, day)), zone))
        assertNotNull(MovementParser.planAlreadyEntered(posted, listOf(plan(day.plusDays(1), day.plusDays(1))), zone))
        // Anotada días después pero con la fecha real de la compra.
        assertNotNull(MovementParser.planAlreadyEntered(posted, listOf(plan(day.plusDays(4), day)), zone))
        // Otra compra del mismo total hecha la semana pasada no cuenta.
        assertNull(MovementParser.planAlreadyEntered(posted, listOf(plan(day.minusDays(7), day.minusDays(7))), zone))
        assertNull(MovementParser.planAlreadyEntered(posted, emptyList(), zone))
    }

    /** Aviso real de publicidad que se leyó como un gasto de S/ 499 con la tarjeta. */
    @Test fun `la publicidad no es un movimiento`() {
        val promo = "¡Regalamos S/500! Compra desde S/499 con tu CMR en colchones y participa del sorteo. Aplican TyC."
        assertTrue(MovementParser.isPromo(promo))
        assertNull(MovementParser.parse(promo, rules, "per.bf.desa"))
        assertNull(MovementParser.parse("Aprovecha 30% de descuento en tu próxima compra. Hasta S/ 100 de ahorro.", rules))
        // Un movimiento de verdad sigue leyéndose aunque el comercio suene a oferta.
        for (real in listOf(
            "Consumo por S/ 45.90 con tu tarjeta de crédito en OFERTAS DEL NORTE",
            "Yapeaste S/ 12.00 a Promociones Lima SAC",
            "Compra por S/ 144.25 con tu CMR en OPENPAY",
        )) {
            assertFalse(real, MovementParser.isPromo(real))
            assertNotNull(real, MovementParser.parse(real, rules))
        }
    }

    @Test fun `una compra anulada es plata que vuelve`() {
        val parsed = MovementParser.parse("Se anuló tu compra de S/ 80.00 en TIENDA SA", rules)!!
        assertEquals(TxType.INCOME, parsed.type)
        assertEquals(8000L, parsed.amountCents)
        assertEquals(TxType.EXPENSE, MovementParser.parse("Compra por S/ 80.00 en TIENDA SA", rules)!!.type)
    }

    @Test fun `el monto se lee aunque lleve un espacio duro`() {
        assertEquals(500L, MovementParser.extractAmount("Yapeaste S/\u00A05.00 a *** *** 271"))
    }
}
