package app.controlfinanciero.data.backup

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Guarda la contraseña del respaldo automático para que la copia diaria no tenga que pedirla.
 * Queda en disco cifrada con una clave del Android Keystore que nunca sale del celular, y fuera
 * de cualquier copia de seguridad del sistema.
 */
@Singleton
class BackupVault @Inject constructor(@ApplicationContext private val context: Context) {

    private val file get() = File(context.noBackupFilesDir, "respaldo.key")

    fun hasPassword(): Boolean = file.exists()

    fun save(password: CharArray) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        file.writeBytes(cipher.iv + cipher.doFinal(String(password).toByteArray()))
    }

    /** Null si no hay contraseña guardada o ya no se puede descifrar (por ejemplo, tras restaurar el celular). */
    fun load(): CharArray? = runCatching {
        val blob = file.readBytes()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, blob, 0, IV_SIZE))
        cipher.doFinal(blob, IV_SIZE, blob.size - IV_SIZE).decodeToString().toCharArray()
    }.getOrNull()

    fun clear() {
        file.delete()
    }

    private fun wrappingKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "respaldo_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
