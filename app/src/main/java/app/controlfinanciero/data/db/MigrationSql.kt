package app.controlfinanciero.data.db

/**
 * Sentencias de cada cambio de versión de la base de datos, por versión de partida. Están aparte
 * de Room para poder probarlas en la computadora contra los esquemas guardados en `app/schemas`.
 */
object MigrationSql {
    val steps: Map<Int, List<String>> = mapOf(
        // Versión 2: ubicación de los movimientos, zonas y viajes.
        1 to listOf(
            "ALTER TABLE `transactions` ADD COLUMN `latitude` REAL",
            "ALTER TABLE `transactions` ADD COLUMN `longitude` REAL",
            "ALTER TABLE `transactions` ADD COLUMN `placeId` INTEGER",
            "ALTER TABLE `transactions` ADD COLUMN `tripExcluded` INTEGER NOT NULL DEFAULT 0",
            "CREATE TABLE IF NOT EXISTS `places` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                "`city` TEXT, `region` TEXT, `country` TEXT, `latitude` REAL NOT NULL, `longitude` REAL NOT NULL)",
            "CREATE TABLE IF NOT EXISTS `trips` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                "`startEpochDay` INTEGER NOT NULL, `endEpochDay` INTEGER NOT NULL, `edited` INTEGER NOT NULL DEFAULT 0, " +
                "`dismissed` INTEGER NOT NULL DEFAULT 0)",
        ),
        // Versión 3: pagos fijos de cada mes y medio de cada movimiento. Lo ya capturado se
        // completa con la app de origen y el texto del aviso.
        2 to listOf(
            "CREATE TABLE IF NOT EXISTS `bills` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                "`amountCents` INTEGER, `dueDay` INTEGER NOT NULL, `categoryId` INTEGER, `paidMonth` TEXT)",
            "ALTER TABLE `transactions` ADD COLUMN `channel` TEXT",
            "UPDATE `transactions` SET `channel` = (SELECT `label` FROM `capture_sources` WHERE `key` = `transactions`.`sourceKey`) " +
                "WHERE `sourceKey` IS NOT NULL AND `sourceKey` NOT IN ('sms', 'compartido')",
            "UPDATE `transactions` SET `channel` = 'Plin' WHERE `rawNotificationId` IN " +
                "(SELECT `id` FROM `raw_notifications` WHERE lower(`text`) LIKE '%plin%')",
        ),
        // Versión 4: pagos fijos que se reparten entre varias personas.
        3 to listOf(
            "ALTER TABLE `bills` ADD COLUMN `sharedAmong` INTEGER NOT NULL DEFAULT 1",
        ),
        // Versión 5: ingresos fijos (el sueldo) junto a los pagos fijos.
        4 to listOf(
            "ALTER TABLE `bills` ADD COLUMN `income` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `bills` ADD COLUMN `accountId` INTEGER",
        ),
        // Versión 6: plata apartada dentro de una cuenta.
        5 to listOf(
            "ALTER TABLE `accounts` ADD COLUMN `reservedCents` INTEGER NOT NULL DEFAULT 0",
        ),
        // Versión 7: metas de ahorro.
        6 to listOf(
            "CREATE TABLE IF NOT EXISTS `goals` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                "`targetCents` INTEGER NOT NULL, `savedCents` INTEGER NOT NULL DEFAULT 0, `dueEpochDay` INTEGER)",
        ),
        // Versión 8: nombres de quien paga por una persona, cuota real del banco y compras hechas
        // para otros (quién debe y cuánto), y enlace entre un gasto y lo que otros deben de él.
        7 to listOf(
            "ALTER TABLE `accounts` ADD COLUMN `aliases` TEXT",
            "ALTER TABLE `transactions` ADD COLUMN `groupId` INTEGER",
            "ALTER TABLE `installment_plans` ADD COLUMN `installmentCents` INTEGER",
            "ALTER TABLE `installment_plans` ADD COLUMN `owedByAccountId` INTEGER",
            "ALTER TABLE `installment_plans` ADD COLUMN `owedCents` INTEGER NOT NULL DEFAULT 0",
        ),
    )
}
