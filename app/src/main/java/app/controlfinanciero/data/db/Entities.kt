package app.controlfinanciero.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * PERSON no es plata propia: lleva lo que alguien te debe (saldo positivo) o lo que tú le debes
 * (saldo negativo). No entra en el disponible.
 */
enum class AccountType {
    CASH, BANK, WALLET, CREDIT_CARD, PERSON;

    /** Plata propia disponible: efectivo, cuentas y billeteras. */
    val holdsMoney: Boolean get() = this == CASH || this == BANK || this == WALLET
}
enum class CategoryKind { EXPENSE, INCOME }
enum class TxType { EXPENSE, INCOME, TRANSFER }
enum class TxSource { MANUAL, NOTIFICATION, SMS, INSTALLMENT }
enum class TxStatus { CONFIRMED, PENDING }
enum class RawStatus { PARSED, UNRECOGNIZED, DUPLICATE, IGNORED }
enum class SourceKind { APP, SMS }

@Serializable
@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: AccountType,
    /** Saldo al crear la cuenta. En tarjetas de crédito es negativo: la deuda inicial. */
    val initialBalanceCents: Long = 0,
    val creditLimitCents: Long? = null,
    /** Día del mes en que cierra la facturación (solo tarjetas). */
    val closingDay: Int? = null,
    /** Día del mes en que vence el pago (solo tarjetas). */
    val dueDay: Int? = null,
    val color: Long = 0xFF0A84FF,
    val archived: Boolean = false,
    val sortOrder: Int = 0,
    /** Parte del saldo que está apartada (una alcancía, plata de otro): no cuenta como libre. */
    @ColumnInfo(defaultValue = "0") val reservedCents: Long = 0,
    /**
     * Solo personas: nombres con los que llegan sus pagos, separados por coma ("Ana Ruiz, Luis
     * Soto" para un grupo). Con ellos un Yape o Plin suyo se reconoce como pago de su deuda.
     */
    val aliases: String? = null,
)

@Serializable
@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: CategoryKind,
    val icon: String,
    val color: Long,
    val parentId: Long? = null,
    val archived: Boolean = false,
    val sortOrder: Int = 0,
)

@Serializable
@Entity(
    tableName = "transactions",
    indices = [Index("occurredAt"), Index("accountId"), Index("categoryId"), Index("installmentPlanId")],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Siempre positivo; el sentido lo da [type]. */
    val amountCents: Long,
    val type: TxType,
    val occurredAt: Long,
    val accountId: Long,
    /** Cuenta destino cuando [type] es TRANSFER (por ejemplo, el pago de la tarjeta). */
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val merchant: String? = null,
    val note: String? = null,
    val source: TxSource = TxSource.MANUAL,
    val status: TxStatus = TxStatus.CONFIRMED,
    /** Paquete de la app o "sms" que originó la captura automática. */
    val sourceKey: String? = null,
    val rawNotificationId: Long? = null,
    val installmentPlanId: Long? = null,
    val installmentNumber: Int? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** Dónde se hizo el movimiento, si se pudo obtener la ubicación. */
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Zona con nombre a la que pertenecen las coordenadas; se completa cuando hay conexión. */
    val placeId: Long? = null,
    /** El usuario lo sacó del viaje que cubre su fecha. */
    @ColumnInfo(defaultValue = "0") val tripExcluded: Boolean = false,
    /** Medio por el que salió o entró: "Yape", "Plin", el banco… Ver [app.controlfinanciero.domain.Channels]. */
    val channel: String? = null,
    /**
     * Une un gasto con lo que otros deben de él: las transferencias "Su parte" llevan el id del
     * gasto. Si todo lo deben otros no hay gasto y llevan el id de la primera transferencia.
     */
    val groupId: Long? = null,
)

/** Zona donde se ha gastado: un distrito o localidad, con el centro de sus coordenadas. */
@Serializable
@Entity(tableName = "places")
data class PlaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val city: String? = null,
    val region: String? = null,
    val country: String? = null,
    val latitude: Double,
    val longitude: Double,
)

/**
 * Viaje: un rango de fechas. Le pertenecen todos los movimientos de esas fechas salvo los marcados
 * con `tripExcluded`. Los detectados automáticamente se recalculan; los que el usuario edita
 * ([edited]) o elimina ([dismissed]) se respetan.
 */
@Serializable
@Entity(tableName = "trips")
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val startEpochDay: Long,
    val endEpochDay: Long,
    @ColumnInfo(defaultValue = "0") val edited: Boolean = false,
    @ColumnInfo(defaultValue = "0") val dismissed: Boolean = false,
)

@Serializable
@Entity(tableName = "installment_plans")
data class InstallmentPlanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val categoryId: Long? = null,
    val description: String,
    val totalCents: Long,
    val installments: Int,
    /** Fecha de la primera cuota, como día epoch. */
    val firstChargeEpochDay: Long,
    val createdAt: Long = System.currentTimeMillis(),
    /**
     * Cuota que cobra el banco, con intereses. Null: el total repartido en partes iguales.
     * [totalCents] sigue siendo el precio de la compra, que es lo que avisa el banco.
     */
    val installmentCents: Long? = null,
    /** Persona que debe devolver [owedCents] del precio de la compra (la compra fue para ella). */
    val owedByAccountId: Long? = null,
    @ColumnInfo(defaultValue = "0") val owedCents: Long = 0,
)

/** Meta de ahorro: un monto al que se quiere llegar, con lo que ya se guardó para ella. */
@Serializable
@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val targetCents: Long,
    /** Lo guardado hasta hoy. Sigue en las cuentas, pero no cuenta como libre para gastar. */
    @ColumnInfo(defaultValue = "0") val savedCents: Long = 0,
    /** Fecha para la que se quiere tener, como día epoch; null si no tiene fecha. */
    val dueEpochDay: Long? = null,
)

@Serializable
@Entity(tableName = "budgets")
data class BudgetEntity(
    @PrimaryKey val categoryId: Long,
    val limitCents: Long,
)

@Entity(tableName = "raw_notifications", indices = [Index("status"), Index("postedAt")])
data class RawNotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceKey: String,
    val kind: SourceKind,
    val sender: String? = null,
    val title: String? = null,
    val text: String,
    val postedAt: Long,
    val status: RawStatus,
    val transactionId: Long? = null,
)

/** App (por nombre de paquete) o "sms" cuyos avisos se revisan en busca de movimientos. */
@Serializable
@Entity(tableName = "capture_sources")
data class CaptureSourceEntity(
    @PrimaryKey val key: String,
    val label: String,
    val kind: SourceKind,
    val enabled: Boolean = true,
    /** Cuenta a la que se asignan sus movimientos; null usa la cuenta por defecto. */
    val accountId: Long? = null,
)

/**
 * Regla de lectura. Coincide cuando el texto contiene todas las [keywords] (separadas por coma,
 * sin distinguir tildes ni mayúsculas). [pattern] es una expresión regular opcional con los grupos
 * `amount` y `party` para extraer con más precisión; si no coincide se usa la extracción genérica.
 */
@Serializable
@Entity(tableName = "parser_rules")
data class ParserRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val keywords: String,
    val pattern: String? = null,
    val direction: TxType,
    val sourceKey: String? = null,
    val enabled: Boolean = true,
    val priority: Int = 0,
    val builtIn: Boolean = false,
)

/** "Este comercio o persona siempre va a esta categoría", aprendido de las correcciones. */
@Serializable
@Entity(tableName = "merchant_rules")
data class MerchantRuleEntity(
    @PrimaryKey val merchantKey: String,
    val categoryId: Long,
)

/**
 * Pago fijo de cada mes: un servicio (internet, celular) o una cuota a alguien. No mueve plata por
 * sí solo: sirve para recordar el vencimiento y saber si el pago del mes ya se registró. Con
 * [income] es al revés: un ingreso que se espera cada mes.
 */
@Serializable
@Entity(tableName = "bills")
data class BillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Monto habitual, si es fijo. */
    val amountCents: Long? = null,
    /** Día del mes en que vence (1 a 31); si el mes es más corto, cae en su último día. */
    val dueDay: Int,
    val categoryId: Long? = null,
    /** Mes ("2026-12") que el usuario marcó a mano como pagado. */
    val paidMonth: String? = null,
    /** Entre cuántas personas se reparte (1: solo tú). El monto es el total que se cobra. */
    @ColumnInfo(defaultValue = "1") val sharedAmong: Int = 1,
    /** Es plata que entra cada mes (el sueldo), no un pago: [dueDay] es el día en que llega. */
    @ColumnInfo(defaultValue = "0") val income: Boolean = false,
    /** Cuenta donde entra un ingreso fijo. */
    val accountId: Long? = null,
)
