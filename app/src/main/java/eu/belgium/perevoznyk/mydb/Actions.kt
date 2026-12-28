package eu.belgium.perevoznyk.mydb

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import android.os.Build
import android.print.PrintAttributes
import android.print.PrintManager
import android.text.TextUtils
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.util.Calendar
import java.util.Locale

/** File-name safe version of a table name. */
fun safeFileName(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_")

fun importMessage(s: BackupStats): String =
    (if (s.tables == 1) "Imported 1 table" else "Imported ${s.tables} tables") + " with ${s.records} records"

fun toast(ctx: Context, message: String) = Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()

/** Keeps only a valid number while typing or pasting: optional leading minus, digits, one decimal separator (. or ,). */
fun cleanNumber(s: String): String {
    val sb = StringBuilder()
    var separator = false
    for (c in s) {
        when {
            c in '0'..'9' -> sb.append(c)
            c == '-' && sb.isEmpty() -> sb.append(c)
            (c == '.' || c == ',') && !separator -> { separator = true; sb.append(c) }
        }
    }
    return sb.toString()
}

/** Time picker (12 or 24 hour clock as set on the phone); the value is always stored as HH:mm. */
fun pickTime(ctx: Context, current: String, onPicked: (String) -> Unit) {
    val parts = current.split(":").mapNotNull { it.toIntOrNull() }
    val now = Calendar.getInstance()
    val hour = parts.getOrNull(0) ?: now[Calendar.HOUR_OF_DAY]
    val minute = parts.getOrNull(1) ?: now[Calendar.MINUTE]
    android.app.TimePickerDialog(
        ctx, { _, h, m -> onPicked(String.format(Locale.ROOT, "%02d:%02d", h, m)) },
        hour, minute, android.text.format.DateFormat.is24HourFormat(ctx)
    ).show()
}

/** Opens http(s), mailto and tel links only; anything else is refused. */
fun openLink(ctx: Context, raw: String) {
    val s = raw.trim()
    val withScheme = if (s.contains("://") || s.startsWith("mailto:") || s.startsWith("tel:")) s else "https://$s"
    val uri = Uri.parse(withScheme)
    if (uri.scheme?.lowercase() !in setOf("http", "https", "mailto", "tel")) {
        toast(ctx, "This kind of link is not supported")
        return
    }
    try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        toast(ctx, "No app can open this link")
    }
}

fun copyToClipboard(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    // Android 13+ shows its own confirmation
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
}

// ---------- share a single record as text ----------

fun recordAsText(t: Tbl, fields: List<Fld>, vals: Map<Long, String>): String {
    val lines = fields.filter { !FieldType.isPhoto(it.type) }.mapNotNull { f ->
        if (f.type == FieldType.BOOLEAN) "${f.name}: ${displayValue(f, vals[f.id].orEmpty())}"
        else vals[f.id]?.takeIf { it.isNotBlank() }?.let { "${f.name}: ${displayValue(f, it)}" }
    }
    return t.name + "\n\n" + lines.joinToString("\n")
}

fun recordSubject(t: Tbl, fields: List<Fld>, vals: Map<Long, String>): String {
    val first = fields.firstNotNullOfOrNull { f ->
        if (FieldType.isPhoto(f.type) || f.type in FieldType.NOT_A_TITLE) null else vals[f.id]?.takeIf { it.isNotBlank() }
    }
    return if (first == null) t.name else "${t.name}: ${first.lines().first()}"
}

fun shareText(ctx: Context, subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    ctx.startActivity(Intent.createChooser(send, "Share record"))
}

// ---------- printing ----------

private fun esc(s: String) = TextUtils.htmlEncode(s).replace("\n", "<br>")

private fun hex(color: Int) = "#%06X".format(0xFFFFFF and color)

private fun headerColors(t: Tbl): Pair<String, String> {
    val bg = t.accent()
    return hex(bg.toArgb()) to (if (onAccent(bg) == Color.Black) "#000" else "#fff")
}

/** HTML for a list of records. Photos are embedded as small data: URIs. Call from a background thread. */
fun tableToHtml(ctx: Context, t: Tbl, fields: List<Fld>, recs: List<Rec>): String {
    val (bg, fg) = headerColors(t)
    val sb = StringBuilder(
        "<html><head><meta charset='utf-8'><style>" +
            "body{font-family:sans-serif;font-size:12px}table{border-collapse:collapse;width:100%}" +
            "td,th{border:1px solid #999;padding:4px;vertical-align:top}" +
            "th{background:$bg;color:$fg}h2{color:$bg}img{max-width:120px;max-height:120px}" +
            "</style></head><body><h2>${esc(t.name)}</h2><table><tr>"
    )
    fields.forEach { sb.append("<th>${esc(it.name)}</th>") }
    sb.append("</tr>")
    for (r in recs) {
        sb.append("<tr>")
        for (f in fields) {
            val v = r.values[f.id].orEmpty()
            sb.append("<td>")
            if (FieldType.isPhoto(f.type)) {
                fileNames(v).take(3).forEach { n -> imageDataUri(ctx, n, 240)?.let { sb.append("<img src='$it'> ") } }
            } else sb.append(esc(displayValue(f, v)))
            sb.append("</td>")
        }
        sb.append("</tr>")
    }
    sb.append("</table></body></html>")
    return sb.toString()
}

/** HTML for one record. Call from a background thread. */
fun recordToHtml(ctx: Context, t: Tbl, fields: List<Fld>, vals: Map<Long, String>): String {
    val (bg, fg) = headerColors(t)
    val sb = StringBuilder(
        "<html><head><meta charset='utf-8'><style>" +
            "body{font-family:sans-serif;font-size:14px}" +
            "h1{background:$bg;color:$fg;padding:16px;border-radius:12px;margin:0 0 16px}" +
            "table{border-collapse:collapse;width:100%}" +
            "td{border-bottom:1px solid #ccc;padding:8px;vertical-align:top}" +
            "td.l{width:30%;color:#555;font-weight:bold}img{max-width:100%;max-height:420px}" +
            "</style></head><body><h1>${esc(t.name)}</h1><table>"
    )
    for (f in fields) {
        val v = vals[f.id].orEmpty()
        if (v.isBlank() && f.type != FieldType.BOOLEAN) continue
        sb.append("<tr><td class='l'>${esc(f.name)}</td><td>")
        if (FieldType.isPhoto(f.type)) fileNames(v).forEach { n -> imageDataUri(ctx, n, 900)?.let { sb.append("<img src='$it'> ") } }
        else sb.append(esc(displayValue(f, v)))
        sb.append("</td></tr>")
    }
    sb.append("</table></body></html>")
    return sb.toString()
}

private var pendingPrint: WebView? = null

/** Opens the system print dialog (also offers "Save as PDF"). Must be called on the main thread with an Activity context. */
fun printHtml(activity: Context, title: String, html: String) {
    val wv = WebView(activity.applicationContext) // application context: no Activity leak
    pendingPrint = wv
    with(wv.settings) {
        javaScriptEnabled = false
        allowFileAccess = false
        allowContentAccess = false
    }
    wv.webViewClient = object : WebViewClient() {
        override fun onPageFinished(view: WebView, url: String?) {
            val pm = activity.getSystemService(Context.PRINT_SERVICE) as PrintManager
            pm.print(title, view.createPrintDocumentAdapter(title), PrintAttributes.Builder().build())
            pendingPrint = null // the print adapter keeps the WebView alive while printing
        }
    }
    wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
}

// ---------- how values are shown and imported ----------

/** "★★★☆☆" for a rating value 1..5, empty text if there is no rating. */
fun stars(v: String): String {
    val n = v.toIntOrNull()?.coerceIn(0, 5) ?: return ""
    return "★".repeat(n) + "☆".repeat(5 - n)
}

private val ISO_DATE = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")
private val TYPED_DATE = Regex("""^(\d{1,2})[./](\d{1,2})[./](\d{4})$""")

/** A stored date (yyyy-MM-dd) as shown to the user: dd.mm.yyyy. */
fun formatDate(v: String): String {
    val (year, month, day) = ISO_DATE.matchEntire(v)?.destructured ?: return v
    return "$day.$month.$year"
}

/** A date typed as dd.mm.yyyy or dd/mm/yyyy (for example in a CSV file) as yyyy-MM-dd; other text is kept. */
fun parseDateInput(v: String): String {
    val text = v.trim()
    val (day, month, year) = TYPED_DATE.matchEntire(text)?.destructured ?: return text
    return runCatching { java.time.LocalDate.of(year.toInt(), month.toInt(), day.toInt()).toString() }.getOrDefault(text)
}

/** Text shown for a value in reports, shared text and the record list. */
fun displayValue(f: Fld, v: String): String = when (f.type) {
    FieldType.BOOLEAN -> if (v == "true") "Yes" else "No"
    FieldType.PRICE -> if (v.isBlank()) "" else "$v ${f.opts.firstOrNull().orEmpty()}".trim()
    FieldType.RATING -> stars(v)
    FieldType.DOCUMENTS -> fileNames(v).joinToString(", ") { displayFileName(it) }
    FieldType.DATE, FieldType.REMINDER -> formatDate(v)
    else -> v
}

/** One-line text for the record list; null = nothing to show. A checked checkbox shows as "✓ Name". */
fun previewText(f: Fld, v: String?): String? = when (f.type) {
    FieldType.BOOLEAN -> if (v == "true") "✓ ${f.name}" else null
    FieldType.DOCUMENTS -> v?.takeIf { it.isNotBlank() }?.let { "📎 " + displayValue(f, it) }
    else -> v?.takeIf { it.isNotBlank() }?.let { displayValue(f, it).replace("\n", " ") }?.takeIf { it.isNotBlank() }
}

/** Converts text from a CSV file to a checkbox value: yes, true, 1, x, ✓ ... are checked, everything else is not. */
fun normalizeBool(s: String): String =
    if (s.trim().lowercase() in setOf("true", "yes", "y", "1", "x", "✓", "✔", "ja", "oui", "waar", "si", "sí", "да")) "true" else ""

/** Cleans a value from a CSV file so that it fits the type of the field it is imported into. */
fun normalizeImport(type: String?, v: String): String = when (type) {
    FieldType.BOOLEAN -> normalizeBool(v)
    FieldType.RATING -> v.trim().toIntOrNull()?.takeIf { it in 1..5 }?.toString().orEmpty()
    FieldType.NUMBER, FieldType.PRICE -> cleanNumber(v.trim())
    FieldType.DATE, FieldType.REMINDER -> parseDateInput(v)
    else -> v
}

// ---------- phone, e-mail, map, attachments, barcode ----------

private fun tryStart(ctx: Context, intent: Intent, failure: String) {
    try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        toast(ctx, failure)
    }
}

fun dial(ctx: Context, number: String) =
    tryStart(ctx, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number.trim(), null)), "No app can place a call")

fun writeEmail(ctx: Context, address: String) =
    tryStart(ctx, Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", address.trim(), null)), "No e-mail app found")

fun openMap(ctx: Context, query: String) =
    tryStart(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query.trim()))), "No map app found")

/** Opens an attached document with another app (through the FileProvider declared in the manifest). */
fun openAttachment(ctx: Context, name: String) {
    val file = attachmentFile(ctx, name)
    if (!file.exists()) {
        toast(ctx, "The file is missing")
        return
    }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
    tryStart(
        ctx,
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        "No app can open this file"
    )
}

/** Google code scanner: runs inside Google Play services, so the app needs no camera permission. */
fun scanBarcode(ctx: Context, onResult: (String) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().enableAutoZoom().build()
    GmsBarcodeScanning.getClient(ctx, options).startScan()
        .addOnSuccessListener { code -> code.rawValue?.let(onResult) }
        .addOnFailureListener { toast(ctx, "Barcode scanning is not available on this device") }
}
