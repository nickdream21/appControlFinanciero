package app.controlfinanciero.data.backup

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cifrado del archivo de backup: AES-256-GCM con clave derivada de la contraseña por
 * PBKDF2-HMAC-SHA256. Formato: cabecera "CFBK1" + sal (16) + IV (12) + texto cifrado.
 */
object BackupCrypto {
    private val MAGIC = "CFBK1".toByteArray(Charsets.US_ASCII)
    private const val SALT_SIZE = 16
    private const val IV_SIZE = 12
    private const val ITERATIONS = 210_000

    fun encrypt(plain: ByteArray, password: CharArray): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT_SIZE).also(random::nextBytes)
        val iv = ByteArray(IV_SIZE).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(MAGIC)
        return MAGIC + salt + iv + cipher.doFinal(plain)
    }

    fun decrypt(blob: ByteArray, password: CharArray): ByteArray {
        val headerSize = MAGIC.size + SALT_SIZE + IV_SIZE
        if (blob.size <= headerSize || !blob.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            throw BackupException("El archivo no es un backup de esta app.")
        }
        val salt = blob.copyOfRange(MAGIC.size, MAGIC.size + SALT_SIZE)
        val iv = blob.copyOfRange(MAGIC.size + SALT_SIZE, headerSize)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(MAGIC)
        return try {
            cipher.doFinal(blob, headerSize, blob.size - headerSize)
        } catch (e: AEADBadTagException) {
            throw BackupException("Contraseña incorrecta o archivo dañado.")
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
