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
    ],
    version = 3,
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

    companion object {
        /** Versión 2: ubicación de los movimientos, zonas y viajes. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `transactions` ADD COLUMN `latitude` REAL")
                db.execSQL("ALTER TABLE `transactions` ADD COLUMN `longitude` REAL")
                db.execSQL("ALTER TABLE `transactions` ADD COLUMN `placeId` INTEGER")
                db.execSQL("ALTER TABLE `transactions` ADD COLUMN `tripExcluded` INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `places` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                        "`city` TEXT, `region` TEXT, `country` TEXT, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `trips` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                        "`startEpochDay` INTEGER NOT NULL, `endEpochDay` INTEGER NOT NULL, `edited` INTEGER NOT NULL DEFAULT 0, " +
                        "`dismissed` INTEGER NOT NULL DEFAULT 0)",
                )
            }
        }

        /** Versión 3: pagos fijos de cada mes. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bills` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                        "`amountCents` INTEGER, `dueDay` INTEGER NOT NULL, `categoryId` INTEGER, `paidMonth` TEXT)",
                )
                // Medio de cada movimiento. Lo ya capturado se completa con la app de origen y el texto del aviso.
                db.execSQL("ALTER TABLE `transactions` ADD COLUMN `channel` TEXT")
                db.execSQL(
                    "UPDATE `transactions` SET `channel` = (SELECT `label` FROM `capture_sources` WHERE `key` = `transactions`.`sourceKey`) " +
                        "WHERE `sourceKey` IS NOT NULL AND `sourceKey` NOT IN ('sms', 'compartido')",
                )
                db.execSQL(
                    "UPDATE `transactions` SET `channel` = 'Plin' WHERE `rawNotificationId` IN " +
                        "(SELECT `id` FROM `raw_notifications` WHERE lower(`text`) LIKE '%plin%')",
                )
            }
        }

        fun create(context: Context): AppDatabase {
            System.loadLibrary("sqlcipher")
            val passphrase = DatabaseKey(context).passphrase()
            return Room.databaseBuilder(context, AppDatabase::class.java, "finanzas.db")
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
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
