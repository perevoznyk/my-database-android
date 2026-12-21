package eu.belgium.perevoznyk.mydb

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** CSV text for the given records (UTF-8 BOM so that Excel detects the encoding). */
fun toCsv(fields: List<Fld>, recs: List<Rec>): String {
    fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
    val sb = StringBuilder("\uFEFF")
    sb.append(fields.joinToString(",") { q(it.name) }).append("\r\n")
    recs.forEach { r -> sb.append(fields.joinToString(",") { q(r.values[it.id].orEmpty()) }).append("\r\n") }
    return sb.toString()
}

/** Reads a file as UTF-8 and falls back to Windows-1252 (typical for older Excel exports). Blocking. */
fun readCsvText(ctx: Context, uri: Uri): String {
    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Cannot open file")
    return try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        String(bytes, charset("windows-1252"))
    }
}

/** Display name of a picked document without its extension; blank if unknown. */
fun displayName(ctx: Context, uri: Uri): String = runCatching {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull().orEmpty().substringBeforeLast('.')

/** Parses CSV text: quotes, line breaks inside quotes and the delimiter (, ; or tab) taken from the first line. */
fun parseCsv(raw: String): List<List<String>> {
    val text = raw.removePrefix("\uFEFF")
    val first = text.lineSequence().firstOrNull().orEmpty()
    val delim = listOf(',', ';', '\t').maxByOrNull { d -> first.count { it == d } } ?: ','
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val sb = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (inQuotes) {
            if (c == '"') {
                if (i + 1 < text.length && text[i + 1] == '"') { sb.append('"'); i++ } else inQuotes = false
            } else sb.append(c)
        } else when (c) {
            '"' -> inQuotes = true
            delim -> { row.add(sb.toString()); sb.clear() }
            '\r' -> {}
            '\n' -> { row.add(sb.toString()); sb.clear(); rows.add(row); row = ArrayList() }
            else -> sb.append(c)
        }
        i++
    }
    if (sb.isNotEmpty() || row.isNotEmpty()) { row.add(sb.toString()); rows.add(row) }
    return rows.filter { r -> r.any { it.isNotBlank() } }
}
