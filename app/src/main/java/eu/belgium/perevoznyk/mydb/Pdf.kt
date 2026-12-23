package eu.belgium.perevoznyk.mydb

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.toArgb
import java.io.OutputStream
import java.time.LocalDate

/** One table of the report: its fields and the records to print. */
class PdfSection(val table: Tbl, val fields: List<Fld>, val records: List<Rec>)

private const val MARGIN = 36f
private const val CELL_PAD = 4f
private const val MAX_CELL_LINES = 30

/**
 * PDF report of the core data (text values, no photos): every table starts on a new page and the
 * column headings repeat on each page. Blocking: call from a background thread.
 */
fun writePdf(sections: List<PdfSection>, out: OutputStream) {
    val usable = sections.map { s -> s to s.fields.filter { !FieldType.isPhoto(it.type) } }
    val wide = usable.any { it.second.size > 4 }
    PdfReport(if (wide) 842 else 595, if (wide) 595 else 842).use { report ->
        for ((section, cols) in usable) report.addSection(section, cols)
        report.writeTo(out)
    }
}

private class PdfReport(private val pageW: Int, private val pageH: Int) : AutoCloseable {
    private val doc = PdfDocument()
    private var page: PdfDocument.Page? = null
    private lateinit var canvas: Canvas
    private var pageNo = 0
    private var y = 0f

    private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = Color.BLACK }
    private val headPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; isFakeBoldText = true }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 16f; isFakeBoldText = true }
    private val smallPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8f; color = 0xFF666666.toInt() }
    private val border = Paint().apply { color = 0xFF999999.toInt(); style = Paint.Style.STROKE; strokeWidth = 0.5f }
    private val fill = Paint()
    private val today = LocalDate.now().toString()

    private fun newPage() {
        page?.let { doc.finishPage(it) }
        pageNo++
        val p = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
        page = p
        canvas = p.canvas
        canvas.drawText("My Database · $today · page $pageNo", MARGIN, pageH - 18f, smallPaint)
        y = MARGIN
    }

    private fun layout(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(MAX_CELL_LINES)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()

    private fun innerWidth(colW: Float) = (colW - 2 * CELL_PAD).toInt().coerceAtLeast(10)

    private fun rowHeight(texts: List<String>, paint: TextPaint, colW: Float): Float =
        (texts.maxOfOrNull { layout(it, paint, innerWidth(colW)).height } ?: 0) + 2 * CELL_PAD

    private fun drawRow(texts: List<String>, paint: TextPaint, colW: Float, background: Int?) {
        val layouts = texts.map { layout(it, paint, innerWidth(colW)) }
        val h = (layouts.maxOfOrNull { it.height } ?: 0) + 2 * CELL_PAD
        if (background != null) {
            fill.color = background
            canvas.drawRect(MARGIN, y, MARGIN + colW * texts.size, y + h, fill)
        }
        layouts.forEachIndexed { i, l ->
            val x = MARGIN + i * colW
            canvas.drawRect(x, y, x + colW, y + h, border)
            canvas.save()
            canvas.translate(x + CELL_PAD, y + CELL_PAD)
            l.draw(canvas)
            canvas.restore()
        }
        y += h
    }

    fun addSection(section: PdfSection, cols: List<Fld>) {
        newPage()
        val t = section.table
        val accent = t.accent()
        titlePaint.color = accent.toArgb()
        canvas.drawText(t.name, MARGIN, y + 16f, titlePaint)
        y += 26f
        val n = section.records.size
        canvas.drawText("$n record${if (n == 1) "" else "s"}", MARGIN, y + 8f, smallPaint)
        y += 20f
        if (cols.isEmpty()) return

        val colW = (pageW - 2 * MARGIN) / cols.size
        val headTexts = cols.map { it.name }
        headPaint.color = if (onAccent(accent) == androidx.compose.ui.graphics.Color.Black) Color.BLACK else Color.WHITE
        drawRow(headTexts, headPaint, colW, accent.toArgb())

        for (r in section.records) {
            val texts = cols.map { displayValue(it, r.values[it.id].orEmpty()) }
            if (y + rowHeight(texts, bodyPaint, colW) > pageH - MARGIN) {
                newPage()
                drawRow(headTexts, headPaint, colW, accent.toArgb())
            }
            drawRow(texts, bodyPaint, colW, null)
        }
    }

    fun writeTo(out: OutputStream) {
        page?.let { doc.finishPage(it) }
        page = null
        doc.writeTo(out)
    }

    override fun close() = doc.close()
}
