package app.controlfinanciero.data.db

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Database(
    entities = [
        AccountEntity::class,
        CategoryEntity::class,
        TransactionEntity::class,
        InstallmentPlanEntity::class,
        BudgetEntity::class,
        RawNotificationEntity::class,
        CaptureSourceEntity::class,
        ParserRuleEntity::class,
        MerchantRuleEntity::class,
        PlaceEntity::class,
        TripEntity::class,
        BillEntity::class,
        GoalEntity::class,
    ],
    version = 8,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun installmentPlanDao(): InstallmentPlanDao
    abstract fun budgetDao(): BudgetDao
    abstract fun captureDao(): CaptureDao
    abstract fun placeDao(): PlaceDao
    abstract fun tripDao(): TripDao
    abstract fun billDao(): BillDao
    abstract fun goalDao(): GoalDao

    companion object {
        val MIGRATION_1_2 = migration(1, 2)
        val MIGRATION_2_3 = migration(2, 3)
        val MIGRATION_3_4 = migration(3, 4)
        val MIGRATION_4_5 = migration(4, 5)
        val MIGRATION_5_6 = migration(5, 6)
        val MIGRATION_6_7 = migration(6, 7)
        val MIGRATION_7_8 = migration(7, 8)

        private fun migration(from: Int, to: Int) = object : Migration(from, to) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MigrationSql.steps.getValue(from).forEach(db::execSQL)
            }
        }

        fun create(context: Context): AppDatabase {
            System.loadLibrary("sqlcipher")
            val passphrase = DatabaseKey(context).passphrase()
            return Room.databaseBuilder(context, AppDatabase::class.java, "finanzas.db")
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                .build()
        }
    }
}

/**
 * Clave de la base de datos: 32 bytes aleatorios guardados en disco cifrados con una clave AES
 * que vive en el Android Keystore y nunca sale del dispositivo.
 */
class DatabaseKey(private val context: Context) {

    fun passphrase(): ByteArray {
        val file = File(context.noBackupFilesDir, "db.key")
        val wrappingKey = wrappingKey()
        if (file.exists()) {
            val blob = file.readBytes()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(128, blob, 0, IV_SIZE))
            return cipher.doFinal(blob, IV_SIZE, blob.size - IV_SIZE)
        }
        val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
        file.writeBytes(cipher.iv + cipher.doFinal(passphrase))
        return passphrase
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
        const val ALIAS = "finanzas_db_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
