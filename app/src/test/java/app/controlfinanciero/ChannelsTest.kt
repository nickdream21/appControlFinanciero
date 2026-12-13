package app.controlfinanciero

import app.controlfinanciero.domain.Channels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChannelsTest {
    @Test
    fun `plin se reconoce por el texto aunque llegue desde la app de un banco`() {
        assertEquals("Plin", Channels.detect("Te plinearon S/ 20.00", "pe.com.interbank.mobilebanking", "Interbank"))
        assertEquals("Plin", Channels.detect("¡Plineaste! S/ 15.00 a Rosa Per*", "compartido", null))
    }

    @Test
    fun `yape por su app o por el texto de la constancia`() {
        assertEquals("Yape", Channels.detect("Luis Alb* te envió un pago por S/ 1", "com.bcp.innovacxion.yapeapp", "Yape"))
        assertEquals("Yape", Channels.detect("¡Yapeaste! S/ 1 Luis Alb*", "compartido", null))
    }

    @Test
    fun `lo demas toma el nombre de la app y el sms queda sin medio`() {
        assertEquals("Banco Falabella", Channels.detect("Compra por S/ 30.00 en Bodega", "per.bf.desa", "Banco Falabella"))
        assertNull(Channels.detect("BCP: consumo de S/ 35.50", "sms", "SMS del banco"))
    }
}
