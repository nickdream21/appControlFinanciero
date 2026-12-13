package app.controlfinanciero.capture

import android.content.Intent
import android.graphics.Rect
import app.controlfinanciero.MainActivity
import app.controlfinanciero.notify.Notifier
import com.google.mlkit.vision.text.Text
import java.time.LocalDate
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.controlfinanciero.BuildConfig
import app.controlfinanciero.core.Money
import app.controlfinanciero.data.db.TxType
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import kotlin.coroutines.resume

/**
 * Recibe una constancia compartida desde otra app ("Compartir" en Yape, Plin o el banco), lee el
 * monto y el destinatario dentro del celular y deja el movimiento en "Por revisar". No muestra
 * datos de la app, así que no pasa por el bloqueo: solo agrega.
 */
@AndroidEntryPoint
class ShareReceiverActivity : ComponentActivity() {

    @Inject lateinit var processor: CaptureProcessor

    @Inject lateinit var statements: StatementInbox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            val message = runCatching { handle(intent) }
                .onFailure { Log.e("Captura", "No se pudo leer lo compartido", it) }
                .getOrDefault("No se pudo leer la constancia. Regístrala con el botón +.")
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private suspend fun handle(intent: Intent?): String {
        if (intent?.action != Intent.ACTION_SEND) return "No hay nada que registrar."
        val image = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        val read = if (image != null) readText(image) else intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().let { it to it }
        val text = read.first

        // Una captura con varios consumos (la lista de la tarjeta) se revisa dentro de la app.
        if (BuildConfig.DEBUG) Log.i("Captura", "compartido | filas=${read.second.replace('\n', '|')}")
        val statement = StatementParser.parse(read.second, LocalDate.now())
        if (statement.items.size >= 2) {
            if (BuildConfig.DEBUG) Log.i("Captura", "compartido | lista de ${statement.items.size} consumos")
            statements.offer(statement)
            startActivity(
                Intent(this, MainActivity::class.java)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(Notifier.EXTRA_DESTINATION, Notifier.DESTINATION_IMPORT),
            )
            return "Revisa los ${statement.items.size} consumos antes de agregarlos."
        }
        if (BuildConfig.DEBUG) Log.i("Captura", "compartido | texto=${text.replace('\n', '|')}")

        val parsed = VoucherParser.parse(text)
            ?: return "No encontré un monto en la constancia. Regístrala con el botón +."
        val created = processor.onVoucher(text, parsed, VoucherParser.sourceOf(text), System.currentTimeMillis())
        val label = if (parsed.type == TxType.INCOME) "Ingreso" else "Gasto"
        val detail = listOfNotNull(Money.format(parsed.amountCents), parsed.party).joinToString(" · ")
        return if (created) "$label agregado a Por revisar: $detail" else "Esa constancia ya estaba registrada."
    }

    /**
     * Reordena lo leído por filas de la imagen: en una lista, el comercio y su monto están en
     * columnas distintas y el lector los entrega separados.
     */
    private fun byRows(result: Text): String {
        val lines = result.textBlocks.flatMap { it.lines }.mapNotNull { line -> line.boundingBox?.let { line to it } }
            .sortedBy { it.second.centerY() }
        val rows = mutableListOf<MutableList<Pair<Text.Line, Rect>>>()
        for (entry in lines) {
            val row = rows.lastOrNull()
            val reference = row?.first()?.second
            // Misma fila si su centro queda cerca del de la primera línea de la fila. El margen es
            // amplio porque el monto suele ir un poco más arriba que el nombre del comercio.
            if (row != null && reference != null && kotlin.math.abs(entry.second.centerY() - reference.centerY()) <= reference.height() * 3 / 4) {
                row += entry
            } else {
                rows += mutableListOf(entry)
            }
        }
        return rows.joinToString("\n") { row -> row.sortedBy { it.second.left }.joinToString(" ") { it.first.text } }
    }

    /**
     * Reconocimiento de texto en el propio celular; la imagen no se envía a ningún servidor.
     * Devuelve el texto como lo agrupa el lector y, aparte, ordenado por filas.
     */
    private suspend fun readText(uri: Uri): Pair<String, String> {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        return try {
            suspendCancellableCoroutine { continuation ->
                recognizer.process(InputImage.fromFilePath(this, uri))
                    .addOnSuccessListener { if (continuation.isActive) continuation.resume(it.text to byRows(it)) }
                    .addOnFailureListener { if (continuation.isActive) continuation.resume("" to "") }
            }
        } finally {
            recognizer.close()
        }
    }
}
