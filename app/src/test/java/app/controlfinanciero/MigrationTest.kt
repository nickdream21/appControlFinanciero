package app.controlfinanciero

import app.controlfinanciero.data.db.MigrationSql
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

/**
 * Cada actualización debe dejar la base de datos igual a una recién creada en la versión nueva,
 * sin perder lo que ya había. Se compara contra los esquemas que Room guarda en `app/schemas`.
 */
class MigrationTest {
    private val schemaDir = File("schemas/app.controlfinanciero.data.db.AppDatabase")
    private val latest = schemaDir.listFiles()!!.mapNotNull { it.nameWithoutExtension.toIntOrNull() }.max()

    private fun schema(version: Int): JsonObject =
        Json.parseToJsonElement(File(schemaDir, "$version.json").readText()).jsonObject.getValue("database").jsonObject

    private fun open(): Connection = DriverManager.getConnection("jdbc:sqlite::memory:")

    private fun Connection.run(sql: String) = createStatement().use { it.execute(sql) }

    private fun Connection.createFrom(version: Int) {
        for (entity in schema(version).getValue("entities").jsonArray) {
            val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
            run(entity.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            entity.jsonObject["indices"]?.jsonArray?.forEach {
                run(it.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
            }
        }
    }

    private fun Connection.migrate(from: Int, to: Int = latest) {
        for (version in from until to) MigrationSql.steps.getValue(version).forEach { run(it) }
    }

    /** Tablas con sus columnas (nombre, tipo, obligatoria, valor por defecto, clave) e índices. */
    private fun Connection.shape(): Map<String, Set<String>> {
        val names = mutableListOf<Pair<String, String>>()
        createStatement().use { st ->
            st.executeQuery("SELECT type, name FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'").use { rs ->
                while (rs.next()) names += rs.getString(1) to rs.getString(2)
            }
        }
        return names.associate { (type, name) ->
            val info = if (type == "table") "table_info" else "index_info"
            val rows = mutableSetOf<String>()
            createStatement().use { st ->
                st.executeQuery("PRAGMA $info(`$name`)").use { rs ->
                    val columns = rs.metaData.columnCount
                    // La primera columna es la posición, que cambia al agregar columnas con ALTER.
                    while (rs.next()) rows += (2..columns).joinToString("|") { rs.getString(it).orEmpty() }
                }
            }
            "$type $name" to rows
        }
    }

    private fun Connection.single(sql: String): String? =
        createStatement().use { st -> st.executeQuery(sql).use { rs -> if (rs.next()) rs.getString(1) else null } }

    @Test
    fun `hay un paso de actualizacion por cada version guardada`() {
        assertEquals((1 until latest).toSet(), MigrationSql.steps.keys)
    }

    @Test
    fun `actualizar desde cualquier version deja el esquema de la ultima`() {
        val expected = open().use { it.createFrom(latest); it.shape() }
        for (from in 1 until latest) {
            val migrated = open().use { it.createFrom(from); it.migrate(from); it.shape() }
            assertEquals("desde la versión $from", expected, migrated)
        }
    }

    @Test
    fun `los pagos fijos existentes quedan sin repartir al pasar a la version 4`() {
        open().use { db ->
            db.createFrom(3)
            db.run("INSERT INTO bills (name, amountCents, dueDay, paidMonth) VALUES ('Internet', 8500, 14, '2026-11')")
            db.migrate(3, 4)
            assertEquals("Internet|8500|14|2026-11|1", db.single("SELECT name||'|'||amountCents||'|'||dueDay||'|'||paidMonth||'|'||sharedAmong FROM bills"))
        }
    }

    @Test
    fun `los pagos fijos existentes no pasan a ser ingresos en la version 5`() {
        open().use { db ->
            db.createFrom(4)
            db.run("INSERT INTO bills (name, amountCents, dueDay, sharedAmong) VALUES ('TeleStream', 8500, 14, 3)")
            db.migrate(4, 5)
            assertEquals("TeleStream|3|0", db.single("SELECT name||'|'||sharedAmong||'|'||income FROM bills"))
            assertEquals(null, db.single("SELECT accountId FROM bills"))
        }
    }

    @Test
    fun `los movimientos se conservan desde la version 1 y reciben su medio`() {
        open().use { db ->
            db.createFrom(1)
            db.run("INSERT INTO capture_sources (`key`, label, kind, enabled) VALUES ('com.billetera', 'Billetera', 'APP', 1)")
            db.run(
                "INSERT INTO transactions (amountCents, type, occurredAt, accountId, source, status, sourceKey, createdAt) " +
                    "VALUES (1250, 'EXPENSE', 1000, 1, 'NOTIFICATION', 'CONFIRMED', 'com.billetera', 1000)",
            )
            db.run(
                "INSERT INTO transactions (amountCents, type, occurredAt, accountId, source, status, createdAt) " +
                    "VALUES (900, 'EXPENSE', 2000, 1, 'MANUAL', 'CONFIRMED', 2000)",
            )
            db.migrate(1)
            assertEquals("2", db.single("SELECT count(*) FROM transactions"))
            assertEquals("Billetera", db.single("SELECT channel FROM transactions WHERE amountCents = 1250"))
            assertEquals(null, db.single("SELECT channel FROM transactions WHERE amountCents = 900"))
            assertEquals("0", db.single("SELECT tripExcluded FROM transactions WHERE amountCents = 900"))
            assertTrue(db.single("SELECT count(*) FROM bills") == "0")
        }
    }
}
