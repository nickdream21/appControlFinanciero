package app.controlfinanciero

import app.controlfinanciero.domain.OwnName
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnNameTest {
    private val owner = "Rosa Elena Pérez Quispe"

    @Test
    fun `nombre completo en mayusculas y sin tildes`() {
        assertTrue(OwnName.matches("ROSA ELENA PEREZ QUISPE", owner))
    }

    @Test
    fun `nombre parcial o recortado con asterisco`() {
        assertTrue(OwnName.matches("Rosa Perez", owner))
        assertTrue(OwnName.matches("Rosa Per*", owner))
    }

    @Test
    fun `otra persona aunque comparta un nombre o apellido`() {
        assertFalse(OwnName.matches("Rosa Maria Flores", owner))
        assertFalse(OwnName.matches("Luis Perez", owner))
        assertFalse(OwnName.matches("Rosa", owner))
    }

    @Test
    fun `sin nombre configurado nunca coincide`() {
        assertFalse(OwnName.matches("Rosa Perez", ""))
        assertFalse(OwnName.matches(null, owner))
    }
}
