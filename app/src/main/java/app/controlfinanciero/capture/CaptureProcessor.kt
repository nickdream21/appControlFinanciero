package app.controlfinanciero.capture

import androidx.room.withTransaction
import app.controlfinanciero.core.normalizedKey
import app.controlfinanciero.data.SeedData
import app.controlfinanciero.data.SettingsStore
import app.controlfinanciero.data.db.AccountType
import app.controlfinanciero.data.db.AppDatabase
import app.controlfinanciero.data.db.RawNotificationEntity
import app.controlfinanciero.data.db.RawStatus
import app.controlfinanciero.data.db.SourceKind
import app.controlfinanciero.data.db.TransactionEntity
import app.controlfinanciero.data.db.TxSource
import app.controlfinanciero.data.db.TxStatus
import app.controlfinanciero.data.db.TxType
import app.controlfinanciero.domain.Channels
import app.controlfinanciero.domain.GeoPoint
import app.controlfinanciero.domain.Ledger
import app.controlfinanciero.domain.People
import app.controlfinanciero.domain.Suggestions
import app.controlfinanciero.domain.OwnName
import app.controlfinanciero.location.LocationProvider
import app.controlfinanciero.location.PlaceResolver
import android.util.Log
import app.controlfinanciero.BuildConfig
import app.controlfinanciero.notify.Notifier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Movimiento por revisar que salió de un aviso: el texto para avisar al usuario y su id. */
data class Captured(val title: String, val txId: Long)

/** Convierte avisos (notificaciones y SMS) en movimientos por revisar. */
@Singleton
class CaptureProcessor @Inject constructor(
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val notifier: Notifier,
    private val location: LocationProvider,
    private val placeResolver: PlaceResolver,
) {
    private val dao = db.captureDao()
    private val txDao = db.transactionDao()
    private val accountDao = db.accountDao()

    // Los avisos llegan en ráfaga y desde hilos distintos; se procesan de uno en uno para que
    // la detección de repetidos vea siempre el resultado del aviso anterior.
    private val mutex = Mutex()

    suspend fun onNotification(packageName: String, title: String?, text: String, postedAt: Long) {
        val source = dao.getSource(packageName) ?: return
        if (!source.enabled || source.kind != SourceKind.APP) return
        // Solo en compilaciones de prueba y solo para las apps elegidas como fuente: muestra qué
        // texto entrega el sistema, para ajustar las reglas. Los avisos de otras apps no se anotan.
        if (BuildConfig.DEBUG) Log.i("Captura", "aviso de $packageName | titulo=$title | texto=$text | monto=${MovementParser.containsAmount(text)}")
        val fullText = MovementParser.notificationText(title, text)
        process(packageName, SourceKind.APP, sender = null, title = title, text = fullText, postedAt = postedAt)
    }

    suspend fun onSms(sender: String?, body: String, receivedAt: Long) {
        val source = dao.getSource(SeedData.SMS_SOURCE_KEY) ?: return
        if (!source.enabled) return
        process(SeedData.SMS_SOURCE_KEY, SourceKind.SMS, sender, title = sender, text = body, postedAt = receivedAt)
    }

    /**
     * Registra una constancia que el usuario compartió con la app. Devuelve false si esa misma
     * constancia ya se había registrado.
     */
    suspend fun onVoucher(text: String, parsed: ParsedMovement, sourceKey: String, receivedAt: Long): Boolean = mutex.withLock {
        if (dao.countSameText(sourceKey, text, 0) > 0) return@withLock false
        val where = location.forMovement()
        val created = db.withTransaction {
            val raw = RawNotificationEntity(
                sourceKey = sourceKey,
                kind = SourceKind.APP,
                sender = null,
                title = "Constancia compartida",
                text = text,
                postedAt = receivedAt,
                status = RawStatus.UNRECOGNIZED,
            )
            materialize(raw.copy(id = dao.insertRaw(raw)), parsed, where)
        }
        if (created != null && where != null) placeResolver.schedule()
        created != null
    }

    /**
     * Vuelve a leer los avisos no reconocidos con las reglas actuales. Se usa después de crear o
     * corregir una regla. Devuelve cuántos se convirtieron en movimientos por revisar.
     */
    suspend fun reprocessUnrecognized(): Int = mutex.withLock {
        val rules = dao.getRules()
        var created = 0
        for (raw in dao.getRawByStatus(RawStatus.UNRECOGNIZED)) {
            val parsed = MovementParser.parse(raw.text, rules, raw.sourceKey) ?: continue
            val title = db.withTransaction { materialize(raw, parsed, where = null) }
            if (title != null) created++
        }
        created
    }

    private suspend fun process(
        sourceKey: String,
        kind: SourceKind,
        sender: String?,
        title: String?,
        text: String,
        postedAt: Long,
    ) = mutex.withLock {
        if (!MovementParser.containsAmount(text)) return@withLock
        if (dao.countSameText(sourceKey, text, postedAt - MovementParser.SAME_TEXT_WINDOW) > 0) return@withLock
        // El mismo aviso vuelve a llegar cuando el lector se reconecta y sigue en la barra. Ya se
        // leyó una vez (aunque el movimiento se haya descartado), así que no se crea de nuevo.
        if (dao.countPostedAt(sourceKey, postedAt) > 0) return@withLock

        val parsed = MovementParser.parse(text, dao.getRules(), sourceKey)

        // Un SMS de un número personal que menciona un monto no es un aviso del banco.
        if (parsed == null && kind == SourceKind.SMS && !looksLikeBankSender(sender)) return@withLock

        // La ubicación se pide antes de abrir la transacción para no retenerla mientras llega el GPS.
        val where = if (parsed != null) location.forMovement() else null

        val created = db.withTransaction {
            val raw = RawNotificationEntity(
                sourceKey = sourceKey,
                kind = kind,
                sender = sender,
                title = title,
                text = text,
                postedAt = postedAt,
                // La publicidad se guarda como ignorada: queda en el registro, no en "No reconocidas".
                status = if (parsed == null && MovementParser.isPromo(text)) RawStatus.IGNORED else RawStatus.UNRECOGNIZED,
            )
            val rawId = dao.insertRaw(raw)
            if (parsed == null) null else materialize(raw.copy(id = rawId), parsed, where)
        }

        if (parsed != null && created != null && settings.settings.first().captureAlerts) {
            val tx = txDao.getById(created.txId)
            // Un gasto se puede confirmar desde el aviso eligiendo una de sus categorías probables.
            val suggestions = if (tx?.type == TxType.EXPENSE) {
                Suggestions.forExpense(tx.categoryId, txDao.getAll(), db.categoryDao().getAll(), postedAt).map { it.id to it.name }
            } else {
                emptyList()
            }
            notifier.movementCaptured(tx?.type ?: parsed.type, parsed.amountCents, created.title, created.txId, suggestions)
        }
        if (created != null && where != null) placeResolver.schedule()
        dao.pruneRaw(postedAt - RAW_RETENTION)
    }

    /**
     * Crea el movimiento por revisar de un aviso ya guardado. Devuelve el texto para avisar al
     * usuario, o null si resultó ser un repetido o no hay cuenta donde registrarlo.
     * Debe llamarse dentro de una transacción.
     */
    private suspend fun materialize(raw: RawNotificationEntity, parsed: ParsedMovement, where: GeoPoint?): Captured? {
        val window = MovementParser.CROSS_SOURCE_WINDOW
        if (parsed.cardPayment) return materializeCardPayment(raw, parsed)
        if (parsed.type != TxType.TRANSFER && OwnName.matches(parsed.party, settings.settings.first().ownerName)) {
            return materializeOwnTransfer(raw, parsed)
        }
        val similar = txDao.findCaptured(parsed.type, parsed.amountCents, raw.postedAt - window, raw.postedAt + window)
        if (MovementParser.isCrossSourceDuplicate(raw.sourceKey, raw.postedAt, similar.map { it.sourceKey to it.occurredAt })) {
            dao.updateRaw(raw.id, RawStatus.DUPLICATE, similar.first().id)
            return null
        }

        val accounts = accountDao.getAll().filter { !it.archived }
        val card = accounts.firstOrNull { it.type == AccountType.CREDIT_CARD }
        val accountId = if (parsed.creditCard && card != null) {
            card.id
        } else {
            dao.getSource(raw.sourceKey)?.accountId?.takeIf { id -> accounts.any { it.id == id } }
                ?: accounts.firstOrNull { it.type == AccountType.BANK }?.id
                ?: accounts.firstOrNull { it.type.holdsMoney }?.id
                ?: accounts.firstOrNull()?.id
                ?: return null
        }

        // Consumo con tarjeta que ya se anotó a mano o al importar la captura del banco: no se
        // duplica. Si el anotado no tenía ubicación, se le pone la de este aviso.
        if (parsed.type == TxType.EXPENSE && accounts.firstOrNull { it.id == accountId }?.type == AccountType.CREDIT_CARD) {
            val twoDays = 2 * 24 * 3_600_000L
            val entered = txDao.findEntered(accountId, parsed.amountCents, raw.postedAt - twoDays, raw.postedAt + twoDays)
            MovementParser.alreadyEntered(raw.postedAt, entered)?.let { existing ->
                if (where != null && existing.latitude == null) {
                    txDao.update(existing.copy(latitude = where.latitude, longitude = where.longitude))
                }
                dao.updateRaw(raw.id, RawStatus.DUPLICATE, existing.id)
                return null
            }
            // El banco avisa el total de una compra que ya está anotada en cuotas.
            val plans = db.installmentPlanDao().findByTotal(accountId, parsed.amountCents)
            MovementParser.planAlreadyEntered(raw.postedAt, plans)?.let { plan ->
                val first = txDao.firstOfPlan(plan.id)
                if (where != null && first != null && first.latitude == null) {
                    txDao.update(first.copy(latitude = where.latitude, longitude = where.longitude))
                }
                dao.updateRaw(raw.id, RawStatus.DUPLICATE, first?.id)
                return null
            }
        }

        // Lo que manda alguien que te debe es el pago de su deuda, no un ingreso nuevo.
        if (parsed.type == TxType.INCOME) {
            val all = accountDao.getAll()
            val debts = People.debts(all, Ledger.balances(all, txDao.getAll(), raw.postedAt))
            People.debtorFor(parsed.party, debts)?.let { debtor ->
                // Su pago ya se anotó a mano (se registró al recibirlo): el aviso es el mismo.
                val twoDays = 2 * 24 * 3_600_000L
                val entered = txDao.getAll().firstOrNull {
                    it.type == TxType.TRANSFER && it.accountId == debtor.account.id && it.source == TxSource.MANUAL &&
                        kotlin.math.abs(it.amountCents - parsed.amountCents) <= 1 && kotlin.math.abs(it.occurredAt - raw.postedAt) <= twoDays
                }
                if (entered != null) {
                    dao.updateRaw(raw.id, RawStatus.DUPLICATE, entered.id)
                    return null
                }
                val txId = txDao.insert(
                    TransactionEntity(
                        amountCents = parsed.amountCents,
                        type = TxType.TRANSFER,
                        occurredAt = raw.postedAt,
                        accountId = debtor.account.id,
                        toAccountId = accountId,
                        merchant = "Pago de ${debtor.account.name}",
                        source = if (raw.kind == SourceKind.SMS) TxSource.SMS else TxSource.NOTIFICATION,
                        status = TxStatus.PENDING,
                        sourceKey = raw.sourceKey,
                        channel = Channels.detect(raw.text, raw.sourceKey, dao.getSource(raw.sourceKey)?.label),
                        rawNotificationId = raw.id,
                    ),
                )
                dao.updateRaw(raw.id, RawStatus.PARSED, txId)
                return Captured("${debtor.account.name} te pagó lo que te debía", txId)
            }
        }

        val categoryId = parsed.party?.normalizedKey()?.let { Suggestions.learnedCategory(it, dao.getMerchantRules()) }
        val txId = txDao.insert(
            TransactionEntity(
                amountCents = parsed.amountCents,
                type = parsed.type,
                occurredAt = raw.postedAt,
                accountId = accountId,
                categoryId = categoryId,
                merchant = parsed.party,
                source = if (raw.kind == SourceKind.SMS) TxSource.SMS else TxSource.NOTIFICATION,
                status = TxStatus.PENDING,
                sourceKey = raw.sourceKey,
                channel = app.controlfinanciero.domain.Channels.detect(
                    // El título "Constancia compartida" es nuestro, no del aviso.
                    if (raw.sourceKey == VoucherParser.SHARED_SOURCE || raw.title == "Constancia compartida") raw.text else listOfNotNull(raw.title, raw.text).joinToString(" "),
                    raw.sourceKey,
                    dao.getSource(raw.sourceKey)?.label,
                ),
                rawNotificationId = raw.id,
                latitude = where?.latitude,
                longitude = where?.longitude,
            ),
        )
        dao.updateRaw(raw.id, RawStatus.PARSED, txId)
        return Captured(parsed.party ?: parsed.ruleName, txId)
    }

    /**
     * Plata que el usuario pasa entre sus propias cuentas (se plinea a sí mismo para pagar la
     * tarjeta): no es ingreso ni gasto. El banco que la recibe y el que la envía pueden avisar los
     * dos; el segundo aviso completa el primero en vez de duplicarlo.
     */
    private suspend fun materializeOwnTransfer(raw: RawNotificationEntity, parsed: ParsedMovement): Captured? {
        val accounts = accountDao.getAll().filter { !it.archived && it.type.holdsMoney }
        val known = dao.getSource(raw.sourceKey)?.accountId?.takeIf { id -> accounts.any { it.id == id } }
        val incoming = parsed.type == TxType.INCOME
        val window = MovementParser.CROSS_SOURCE_WINDOW

        val other = txDao.findCaptured(TxType.TRANSFER, parsed.amountCents, raw.postedAt - window, raw.postedAt + window)
            .firstOrNull { it.sourceKey != raw.sourceKey }
        if (other != null) {
            if (known != null && known != other.accountId && known != other.toAccountId) {
                txDao.update(if (incoming) other.copy(toAccountId = known) else other.copy(accountId = known))
            }
            dao.updateRaw(raw.id, RawStatus.DUPLICATE, other.id)
            return null
        }

        val here = known ?: accounts.firstOrNull { it.type == AccountType.BANK }?.id ?: accounts.firstOrNull()?.id
        val there = accounts.firstOrNull { it.id != here }?.id
        if (here == null || there == null) {
            // Con una sola cuenta no hay entre qué mover: el total no cambia.
            dao.updateRaw(raw.id, RawStatus.IGNORED, null)
            return null
        }
        val txId = txDao.insert(
            TransactionEntity(
                amountCents = parsed.amountCents,
                type = TxType.TRANSFER,
                occurredAt = raw.postedAt,
                accountId = if (incoming) there else here,
                toAccountId = if (incoming) here else there,
                source = if (raw.kind == SourceKind.SMS) TxSource.SMS else TxSource.NOTIFICATION,
                status = TxStatus.PENDING,
                sourceKey = raw.sourceKey,
                channel = Channels.detect(raw.text, raw.sourceKey, dao.getSource(raw.sourceKey)?.label),
                rawNotificationId = raw.id,
            ),
        )
        dao.updateRaw(raw.id, RawStatus.PARSED, txId)
        return Captured("Entre tus cuentas", txId)
    }

    /**
     * Abono a la tarjeta de crédito: sale de la cuenta enlazada a la app que avisa (o de la cuenta
     * bancaria) y baja la deuda de la tarjeta. Si ya se registró con "Registrar pago", no se repite.
     */
    private suspend fun materializeCardPayment(raw: RawNotificationEntity, parsed: ParsedMovement): Captured? {
        val accounts = accountDao.getAll().filter { !it.archived }
        val card = accounts.firstOrNull { it.type == AccountType.CREDIT_CARD }
        val from = dao.getSource(raw.sourceKey)?.accountId?.takeIf { id -> accounts.any { it.id == id && it.type.holdsMoney } }
            ?: accounts.firstOrNull { it.type == AccountType.BANK }?.id
            ?: accounts.firstOrNull { it.type.holdsMoney }?.id
        if (card == null || from == null) {
            dao.updateRaw(raw.id, RawStatus.IGNORED, null)
            return null
        }
        val day = 24 * 3_600_000L
        val existing = txDao.findCardPayments(card.id, parsed.amountCents, raw.postedAt - day, raw.postedAt + day).firstOrNull()
        if (existing != null) {
            dao.updateRaw(raw.id, RawStatus.DUPLICATE, existing.id)
            return null
        }
        val txId = txDao.insert(
            TransactionEntity(
                amountCents = parsed.amountCents,
                type = TxType.TRANSFER,
                occurredAt = raw.postedAt,
                accountId = from,
                toAccountId = card.id,
                merchant = "Pago de ${card.name}",
                source = if (raw.kind == SourceKind.SMS) TxSource.SMS else TxSource.NOTIFICATION,
                status = TxStatus.PENDING,
                sourceKey = raw.sourceKey,
                rawNotificationId = raw.id,
            ),
        )
        dao.updateRaw(raw.id, RawStatus.PARSED, txId)
        return Captured("Pago de ${card.name}", txId)
    }

    /** Los bancos escriben desde códigos cortos o remitentes con letras, no desde celulares. */
    private fun looksLikeBankSender(sender: String?): Boolean {
        if (sender.isNullOrBlank()) return false
        return sender.any { it.isLetter() } || sender.count { it.isDigit() } <= 6
    }

    private companion object {
        const val RAW_RETENTION = 90L * 24 * 60 * 60 * 1000
    }
}
