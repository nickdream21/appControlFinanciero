package app.controlfinanciero

import app.controlfinanciero.capture.VoucherParser
import app.controlfinanciero.data.db.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Textos como los entrega el lector de imágenes: una línea por bloque, con errores. */
class VoucherParserTest {

    @Test fun yapeVoucher() {
        val text = """
            ¡Yapeaste!
            S/ 25
            Maria Lopez Q.
            12 dic. 2026 - 08:07 p. m.
            CÓDIGO DE SEGURIDAD
            1 2 3
            DATOS DE LA TRANSACCIÓN
            Nro. de celular
            *** *** 456
            Destino
            Yape
            Nro. de operación
            01234567
        """.trimIndent()
        val parsed = VoucherParser.parse(text)!!
        assertEquals(TxType.EXPENSE, parsed.type)
        assertEquals(2500L, parsed.amountCents)
        assertEquals("Maria Lopez Q", parsed.party)
        assertEquals(VoucherParser.YAPE_SOURCE, VoucherParser.sourceOf(text))
    }

    /** Tal como el lector entregó una constancia real de Yape 3.72 (nombre y números cambiados). */
    @Test fun realYapeVoucherAsRead() {
        val text = listOf(
            "S/", "¡Yapeaste!", "S/1", "Rosa Mar*", "O 12 dic. 2026 | 08:06 p. m.", "cóDIGO DE SEGURIDAD",
            "DATOS DE LA TRANSACCIÓN", "Nro. de celular", "Destino", "Nro. de operación", "AVENIDA", "GRAU",
            "2", "6 7", "*** *** 123", "Yape", "12345678",
        ).joinToString("\n")
        val parsed = VoucherParser.parse(text)!!
        assertEquals(TxType.EXPENSE, parsed.type)
        assertEquals(100L, parsed.amountCents)
        assertEquals("Rosa Mar", parsed.party)
        assertEquals(VoucherParser.YAPE_SOURCE, VoucherParser.sourceOf(text))
    }

    @Test fun amountWithoutCurrencySymbol() {
        val parsed = VoucherParser.parse("iYapeaste!\n1.50\nJuan Perez\n12 dic. 2026\nDestino\nPlin")!!
        assertEquals(150L, parsed.amountCents)
        assertEquals("Juan Perez", parsed.party)
    }

    @Test fun symbolAndNumberOnDifferentLines() {
        val parsed = VoucherParser.parse("Transferencia exitosa\nS/\n1,250.00\nBodega Don Lucho\nNro. de operación\n998877")!!
        assertEquals(125000L, parsed.amountCents)
        assertEquals("Bodega Don Lucho", parsed.party)
        assertEquals(VoucherParser.SHARED_SOURCE, VoucherParser.sourceOf("Transferencia exitosa"))
    }

    @Test fun imageWithoutAmountIsRejected() {
        assertNull(VoucherParser.parse("Hola\nNos vemos mañana"))
        assertNull(VoucherParser.parse(""))
    }
}
