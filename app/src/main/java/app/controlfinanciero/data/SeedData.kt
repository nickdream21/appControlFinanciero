package app.controlfinanciero.data

import app.controlfinanciero.data.db.AccountEntity
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.CaptureSourceEntity
import app.controlfinanciero.data.db.CategoryEntity
import app.controlfinanciero.data.db.CategoryKind
import app.controlfinanciero.data.db.ParserRuleEntity
import app.controlfinanciero.data.db.SourceKind
import app.controlfinanciero.data.db.TxType

/** Datos con los que arranca una instalación nueva. Todo es editable después desde la app. */
object SeedData {

    const val SMS_SOURCE_KEY = "sms"

    val accounts = listOf(
        AccountEntity(name = "Efectivo", type = AccountType.CASH, color = 0xFF34C759, sortOrder = 0),
        AccountEntity(name = "Cuenta bancaria", type = AccountType.BANK, color = 0xFF0A84FF, sortOrder = 1),
    )

    private fun expense(order: Int, name: String, icon: String, color: Long) =
        CategoryEntity(name = name, kind = CategoryKind.EXPENSE, icon = icon, color = color, sortOrder = order)

    private fun income(order: Int, name: String, icon: String, color: Long) =
        CategoryEntity(name = name, kind = CategoryKind.INCOME, icon = icon, color = color, sortOrder = order)

    val categories = listOf(
        expense(0, "Comida", "restaurant", 0xFFFF9500),
        expense(1, "Supermercado", "cart", 0xFF34C759),
        expense(2, "Transporte", "car", 0xFF0A84FF),
        expense(3, "Vivienda", "home", 0xFF5E5CE6),
        expense(4, "Servicios", "bolt", 0xFFFFCC00),
        expense(5, "Salud", "health", 0xFFFF375F),
        expense(6, "Educación", "school", 0xFF64D2FF),
        expense(7, "Ocio", "movie", 0xFFBF5AF2),
        expense(8, "Compras", "bag", 0xFFFF6482),
        expense(9, "Suscripciones", "repeat", 0xFF30B0C7),
        expense(10, "Familia", "family", 0xFFAC8E68),
        expense(11, "Mascotas", "pets", 0xFFA2845E),
        expense(12, "Otros gastos", "more", 0xFF8E8E93),
        income(0, "Sueldo", "work", 0xFF34C759),
        income(1, "Negocio", "store", 0xFF30B0C7),
        income(2, "Me devolvieron", "swap", 0xFF0A84FF),
        income(3, "Otros ingresos", "savings", 0xFF8E8E93),
    )

    /**
     * Apps conocidas de pagos en Perú. Los nombres de paquete pueden cambiar; desde
     * Ajustes > Captura automática se puede agregar cualquier app instalada.
     */
    val sources = listOf(
        CaptureSourceEntity("com.bcp.innovacxion.yapeapp", "Yape", SourceKind.APP),
        CaptureSourceEntity("com.bcp.bank.bcp", "BCP", SourceKind.APP),
        CaptureSourceEntity("pe.com.interbank.mobilebanking", "Interbank", SourceKind.APP),
        CaptureSourceEntity("com.bbva.nxt_peru", "BBVA", SourceKind.APP),
        CaptureSourceEntity("pe.com.scotiabank.blpm.android.client", "Scotiabank", SourceKind.APP),
        CaptureSourceEntity(SMS_SOURCE_KEY, "SMS del banco", SourceKind.SMS, enabled = false),
        CaptureSourceEntity("per.bf.desa", "Banco Falabella", SourceKind.APP),
        CaptureSourceEntity("com.google.android.apps.walletnfcrel", "Billetera de Google", SourceKind.APP),
    )

    /** Subcategorías de "Servicios", para elegir qué servicio se pagó. */
    val serviceChildren = listOf(
        Triple("Internet", "wifi", 0xFF0A84FF),
        Triple("Celular", "phone", 0xFF30B0C7),
        Triple("Luz", "bolt", 0xFFFFCC00),
        Triple("Agua", "home", 0xFF64D2FF),
        Triple("Gas", "fuel", 0xFFFF9500),
        Triple("Cable y TV", "movie", 0xFFBF5AF2),
    )

    /** Fuentes agregadas después de la primera versión; también se suman a instalaciones que ya existen. */
    val addedLater get() = sources.filter { it.key in setOf("per.bf.desa", "com.google.android.apps.walletnfcrel") }

    private fun rule(priority: Int, name: String, keywords: String, direction: TxType, pattern: String? = null) =
        ParserRuleEntity(
            name = name,
            keywords = keywords,
            pattern = pattern,
            direction = direction,
            priority = priority,
            builtIn = true,
        )

    private const val AMOUNT = "S/\\.?\\s*(?<amount>\\d[\\d.,]*)"

    /**
     * Reglas iniciales, escritas a partir de los formatos habituales de estos avisos. Hay que
     * afinarlas con textos reales: las que no calcen aparecerán en "No reconocidas".
     */
    val rules = listOf(
        rule(100, "Yape recibido", "te envio un pago", TxType.INCOME, "(?:.*Yape!\\s*)?(?<party>.+?) te envi[oó] un pago por $AMOUNT"),
        rule(99, "Yape enviado", "yapeaste", TxType.EXPENSE, "Yapeaste $AMOUNT a (?<party>[^.\\n]+)"),
        rule(98, "Te yapearon", "te yapearon", TxType.INCOME),
        rule(97, "Te yapeó", "te yapeo", TxType.INCOME),
        rule(96, "Plin recibido", "te plinearon", TxType.INCOME),
        rule(95, "Te plineó", "te plineo", TxType.INCOME),
        rule(94, "Plin enviado", "plineaste", TxType.EXPENSE, "Plineaste $AMOUNT a (?<party>[^.\\n]+)"),
        rule(90, "Consumo con tarjeta", "consumo", TxType.EXPENSE, "consumo.*?$AMOUNT.*?\\ben (?<party>[^.\\n]+)"),
        rule(89, "Compra", "compra", TxType.EXPENSE),
        rule(88, "Pago realizado", "pagaste", TxType.EXPENSE),
        rule(87, "Retiro", "retiro", TxType.EXPENSE),
        rule(86, "Transferencia enviada", "transferiste", TxType.EXPENSE),
        rule(85, "Envío de dinero", "enviaste", TxType.EXPENSE),
        rule(84, "Cargo", "cargo", TxType.EXPENSE),
        rule(80, "Dinero recibido", "recibiste", TxType.INCOME),
        rule(79, "Te enviaron", "te envio", TxType.INCOME),
        rule(78, "Te enviaron (plural)", "te enviaron", TxType.INCOME),
        rule(77, "Te transfirieron", "te transfir", TxType.INCOME),
        rule(76, "Abono", "abon", TxType.INCOME),
        rule(75, "Depósito", "deposit", TxType.INCOME),
    )
}
