package app.controlfinanciero.report

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.TextPaint
import androidx.core.content.FileProvider
import app.controlfinanciero.domain.MonthClose
import app.controlfinanciero.domain.ReportLine
import app.controlfinanciero.domain.ReportStyle
import java.io.File

/** Dibuja el cierre de mes en un PDF tamaño A4 y lo ofrece para compartir o guardar. */
object MonthPdf {
    private const val WIDTH = 595
    private const val HEIGHT = 842
    private const val MARGIN = 48f

    /** Escribe el PDF en la carpeta de reportes de la caché; cada mes reemplaza su archivo anterior. */
    fun write(context: Context, close: MonthClose): File {
        val folder = File(context.cacheDir, "reportes").apply { mkdirs() }
        val file = File(folder, "cierre-${close.month}.pdf")
        val document = PdfDocument()
        try {
            draw(document, close.lines())
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
        return file
    }

    fun share(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.actualizaciones", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(file.name, uri)
        context.startActivity(Intent.createChooser(send, "Cierre de mes").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun paint(size: Float, bold: Boolean = false, gray: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        color = if (gray) 0xFF6B6B70.toInt() else 0xFF1C1C1E.toInt()
    }

    private fun draw(document: PdfDocument, lines: List<ReportLine>) {
        val title = paint(22f, bold = true)
        val section = paint(13f, bold = true)
        val row = paint(11f)
        val note = paint(10f, gray = true)
        val rule = Paint().apply { color = 0xFFD1D1D6.toInt(); strokeWidth = 0.5f }

        var number = 1
        var page = document.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, number).create())
        var y = MARGIN + 20
        fun room(needed: Float) {
            if (y + needed <= HEIGHT - MARGIN) return
            document.finishPage(page)
            number++
            page = document.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, number).create())
            y = MARGIN + 12
        }

        for (line in lines) {
            val canvas = page.canvas
            when (line.style) {
                ReportStyle.TITLE -> {
                    canvas.drawText(line.left, MARGIN, y, title)
                    y += 14
                }
                ReportStyle.SECTION -> {
                    room(60f)
                    y += 22
                    page.canvas.drawText(line.left, MARGIN, y, section)
                    y += 6
                    page.canvas.drawLine(MARGIN, y, WIDTH - MARGIN, y, rule)
                    y += 6
                }
                ReportStyle.ROW -> {
                    room(18f)
                    y += 14
                    val amountWidth = row.measureText(line.right)
                    val label = android.text.TextUtils.ellipsize(line.left, row, WIDTH - 2 * MARGIN - amountWidth - 16, android.text.TextUtils.TruncateAt.END)
                    page.canvas.drawText(label.toString(), MARGIN, y, row)
                    page.canvas.drawText(line.right, WIDTH - MARGIN - amountWidth, y, row)
                    y += 4
                }
                ReportStyle.NOTE -> {
                    // Partido a mano en renglones que quepan en el ancho de la página.
                    val words = line.left.split(' ')
                    var current = ""
                    val wrapped = mutableListOf<String>()
                    for (word in words) {
                        val candidate = if (current.isEmpty()) word else "$current $word"
                        if (note.measureText(candidate) > WIDTH - 2 * MARGIN && current.isNotEmpty()) {
                            wrapped += current
                            current = word
                        } else {
                            current = candidate
                        }
                    }
                    if (current.isNotEmpty()) wrapped += current
                    for (text in wrapped) {
                        room(16f)
                        y += 14
                        page.canvas.drawText(text, MARGIN, y, note)
                    }
                    y += 2
                }
            }
        }
        document.finishPage(page)
    }
}
