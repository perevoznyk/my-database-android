package eu.belgium.perevoznyk.mydb

import android.content.Context
import android.util.Base64
import android.util.JsonReader
import android.util.JsonWriter
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.time.LocalDateTime
import java.util.UUID

/**
 * JSON files with tables, fields, records, photos and table icons (photos are Base64 encoded).
 * One format is used for the full backup (kind = "backup"), a single exported table (kind = "table") and a
 * table template (kind = "template": the definition only, "records" is empty).
 * Reading and writing are streamed, so large files do not need much memory.
 *
 *  { "app", "format", "kind", "exported",
 *    "tables": [ { "name", "color", "icon", "fields": [ {name,type,opts[]} ], "records": [ [value per field] ] } ],
 *    "files":  { "img": { name: base64 }, "icons": { name: base64 } } }
 */
private const val APP_ID = "eu.belgium.perevoznyk.mydb"
private const val FORMAT = 1
private const val KIND_BACKUP = "backup"
private const val KIND_TABLE = "table"
private const val KIND_TEMPLATE = "template"

class BackupException(message: String) : Exception(message)

/** lastTableId = id of the last table that was imported (-1 if none). */
data class BackupStats(val tables: Int, val records: Int, val files: Int, val lastTableId: Long = -1)

// ---------- writing ----------

/** Full backup of everything. Blocking: call from a background thread. */
fun writeBackup(ctx: Context, db: Db, out: OutputStream) = writeTables(ctx, db, db.tables(), KIND_BACKUP, out)

/** One table with its structure, records, photos and icon. Blocking: call from a background thread. */
fun writeTableFile(ctx: Context, db: Db, table: Tbl, out: OutputStream) =
    writeTables(ctx, db, listOf(table), KIND_TABLE, out)

/** The definition of a table only (name, colour, icon, fields and their settings), without any records. */
fun writeTemplateFile(ctx: Context, db: Db, table: Tbl, out: OutputStream) =
    writeTables(ctx, db, listOf(table), KIND_TEMPLATE, out, withData = false)

private fun writeTables(
    ctx: Context, db: Db, tables: List<Tbl>, kind: String, out: OutputStream, withData: Boolean = true
) {
    val w = JsonWriter(BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8)))
    val files = LinkedHashSet<String>() // photos and documents
    val icons = LinkedHashSet<String>()
    w.beginObject()
    w.name("app").value(APP_ID)
    w.name("format").value(FORMAT.toLong())
    w.name("kind").value(kind)
    w.name("exported").value(LocalDateTime.now().toString())
    w.name("tables").beginArray()
    for (t in tables) {
        val fields = db.fields(t.id)
        w.beginObject()
        w.name("name").value(t.name)
        w.name("color").value(t.color.toLong())
        w.name("icon").value(t.icon)
        w.name("favorite").value(withData && t.favorite)
        if (t.icon.isNotEmpty()) icons.add(t.icon)
        w.name("fields").beginArray()
        for (f in fields) {
            w.beginObject()
            w.name("name").value(f.name)
            w.name("type").value(f.type)
            w.name("opts").beginArray()
            f.opts.forEach { w.value(it) }
            w.endArray()
            w.endObject()
        }
        w.endArray()
        w.name("records").beginArray()
        // records() lists the newest first; write the oldest first so that a restore keeps the order
        for (r in if (withData) db.records(t.id).asReversed() else emptyList()) {
            w.beginArray()
            for (f in fields) {
                val v = r.values[f.id].orEmpty()
                w.value(v)
                if (FieldType.isFile(f.type)) files.addAll(fileNames(v))
            }
            w.endArray()
        }
        w.endArray()
        w.endObject()
    }
    w.endArray()
    w.name("files").beginObject()
    writeFiles(w, "img", files.filter { !it.startsWith("doc_") }.toSet()) { imageFile(ctx, it) }
    writeFiles(w, "docs", files.filter { it.startsWith("doc_") }.toSet()) { docFile(ctx, it) }
    writeFiles(w, "icons", icons) { iconFile(ctx, it) }
    w.endObject()
    w.endObject()
    w.close()
}

private fun writeFiles(w: JsonWriter, group: String, names: Set<String>, file: (String) -> File) {
    w.name(group).beginObject()
    for (n in names) {
        val f = file(n)
        if (f.exists()) w.name(n).value(Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
    }
    w.endObject()
}

// ---------- full restore ----------

/**
 * Replaces ALL current data with the backup. The database part is one transaction: if the file is
 * damaged, nothing is changed. Blocking: call from a background thread.
 */
fun restoreBackup(ctx: Context, db: Db, input: InputStream): BackupStats {
    val staging = File(ctx.filesDir, "restore_tmp")
    staging.deleteRecursively()
    staging.mkdirs()
    var tables = 0
    var records = 0
    try {
        val r = JsonReader(BufferedReader(InputStreamReader(input, Charsets.UTF_8)))
        db.runInTransaction {
            db.deleteAllData()
            var recognised = false
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "app" -> {
                        if (r.nextString() != APP_ID) throw BackupException("This file is not from this app.")
                        recognised = true
                    }
                    "format" -> if (r.nextInt() > FORMAT) throw BackupException("This file was made by a newer version of the app.")
                    "kind" -> if (r.nextString() != KIND_BACKUP) {
                        throw BackupException("This is not a full backup. Use “Import a table file” or “Create a table from a template”.")
                    }
                    "tables" -> {
                        if (!recognised) throw BackupException("This file is not from this app.")
                        r.beginArray()
                        while (r.hasNext()) { records += readTable(r, db, null, null, null).records; tables++ }
                        r.endArray()
                    }
                    "files" -> readFilesInto(r, staging)
                    else -> r.skipValue()
                }
            }
            r.endObject()
            if (!recognised) throw BackupException("This file is not from this app.")
        }
    } catch (e: BackupException) {
        staging.deleteRecursively()
        throw e
    } catch (e: Exception) {
        staging.deleteRecursively()
        throw BackupException("The backup file is damaged or unreadable.")
    }
    // The database now matches the backup: swap in the restored photos and icons.
    var files = 0
    for (group in listOf("img", "docs", "icons")) {
        val target = File(ctx.filesDir, group)
        target.deleteRecursively()
        val restored = File(staging, group)
        if (restored.exists()) {
            files += restored.listFiles()?.size ?: 0
            restored.renameTo(target)
        }
    }
    staging.deleteRecursively()
    return BackupStats(tables, records, files)
}

// ---------- import of table files (adds tables, keeps existing data) ----------

/**
 * Adds the table(s) of a file to the existing data. Table names that already exist get a number appended,
 * and photos / icons get new file names, so an imported copy never shares files with the original.
 * Blocking: call from a background thread.
 */
fun importTables(ctx: Context, db: Db, input: InputStream, definitionOnly: Boolean = false): BackupStats {
    val photoNames = HashMap<String, String>() // name in file -> new name
    val iconNames = HashMap<String, String>()
    val written = ArrayList<File>()
    val taken = db.tables().map { it.name.lowercase() }.toMutableSet()
    val uniqueName = { base: String ->
        var n = base
        var i = 2
        while (n.lowercase() in taken) { n = "$base ($i)"; i++ }
        taken.add(n.lowercase())
        n
    }
    val remapPhoto = { old: String ->
        photoNames.getOrPut(old) {
            if (old.startsWith("doc_")) "doc_${UUID.randomUUID()}_${displayFileName(old)}" else "img_${UUID.randomUUID()}.jpg"
        }
    }
    val remapIcon = { old: String -> iconNames.getOrPut(old) { "icon_${UUID.randomUUID()}.jpg" } }
    var tables = 0
    var records = 0
    var lastId = -1L
    try {
        val r = JsonReader(BufferedReader(InputStreamReader(input, Charsets.UTF_8)))
        db.runInTransaction {
            var recognised = false
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "app" -> {
                        if (r.nextString() != APP_ID) throw BackupException("This file is not from this app.")
                        recognised = true
                    }
                    "format" -> if (r.nextInt() > FORMAT) throw BackupException("This file was made by a newer version of the app.")
                    "tables" -> {
                        if (!recognised) throw BackupException("This file is not from this app.")
                        r.beginArray()
                        while (r.hasNext()) {
                            val t = readTable(r, db, remapPhoto, remapIcon, uniqueName, definitionOnly)
                            records += t.records; tables++; lastId = t.id
                        }
                        r.endArray()
                    }
                    "files" -> readFilesRemapped(r, ctx, photoNames, iconNames, written)
                    else -> r.skipValue()
                }
            }
            r.endObject()
            if (!recognised) throw BackupException("This file is not from this app.")
        }
    } catch (e: BackupException) {
        written.forEach { it.delete() }
        throw e
    } catch (e: Exception) {
        written.forEach { it.delete() }
        throw BackupException("The file is damaged or unreadable.")
    }
    return BackupStats(tables, records, written.size, lastId)
}

// ---------- shared reading code ----------

private class TableRead(val id: Long, val records: Int)

/**
 * Reads one table object and inserts it. The remap functions (null when restoring a backup) rename photo and icon
 * files, [uniqueName] makes the table name unique.
 */
private fun readTable(
    r: JsonReader, db: Db,
    remapPhoto: ((String) -> String)?, remapIcon: ((String) -> String)?, uniqueName: ((String) -> String)?,
    definitionOnly: Boolean = false
): TableRead {
    var name = ""
    var color = 0
    var icon = ""
    var favorite = false
    val specs = ArrayList<FieldSpec>()
    var tid = -1L
    var count = 0
    // favorites are kept when restoring a backup, but not for imported copies
    fun create() { tid = db.addTable(uniqueName?.invoke(name) ?: name, color, icon, specs, favorite && uniqueName == null) }

    r.beginObject()
    while (r.hasNext()) {
        when (r.nextName()) {
            "name" -> name = r.nextString()
            "color" -> color = r.nextLong().toInt()
            "favorite" -> favorite = r.nextBoolean()
            "icon" -> {
                val raw = r.nextString()
                icon = if (raw.isNotEmpty() && remapIcon != null) remapIcon(File(raw).name) else raw
            }
            "fields" -> {
                r.beginArray()
                while (r.hasNext()) specs.add(readField(r))
                r.endArray()
            }
            "records" -> if (definitionOnly) r.skipValue() else {
                if (tid < 0) create()
                val fids = db.fields(tid).map { it.id } // same order as specs
                val photoColumns = specs.map { FieldType.isFile(it.type) }
                r.beginArray()
                while (r.hasNext()) {
                    val values = HashMap<Long, String>()
                    r.beginArray()
                    var i = 0
                    while (r.hasNext()) {
                        var v = r.nextString()
                        if (v.isNotEmpty() && remapPhoto != null && photoColumns.getOrNull(i) == true) {
                            v = fileNames(v).joinToString("|") { remapPhoto(File(it).name) }
                        }
                        fids.getOrNull(i)?.let { values[it] = v }
                        i++
                    }
                    r.endArray()
                    db.saveRecord(tid, null, values)
                    count++
                }
                r.endArray()
            }
            else -> r.skipValue()
        }
    }
    r.endObject()
    if (tid < 0) create() // table without records
    return TableRead(tid, count)
}

private fun readField(r: JsonReader): FieldSpec {
    var name = ""
    var type = FieldType.TEXT
    val opts = ArrayList<String>()
    r.beginObject()
    while (r.hasNext()) {
        when (r.nextName()) {
            "name" -> name = r.nextString()
            "type" -> type = r.nextString().takeIf { it in FieldType.ALL } ?: FieldType.TEXT
            "opts" -> {
                r.beginArray()
                while (r.hasNext()) opts.add(r.nextString())
                r.endArray()
            }
            else -> r.skipValue()
        }
    }
    r.endObject()
    return FieldSpec(null, name, type, opts)
}

/** Restore: writes the Base64 files into the staging folder (not yet visible to the app). */
private fun readFilesInto(r: JsonReader, staging: File) {
    r.beginObject()
    while (r.hasNext()) {
        val group = r.nextName()
        if (group != "img" && group != "docs" && group != "icons") { r.skipValue(); continue }
        val dir = File(staging, group).apply { mkdirs() }
        r.beginObject()
        while (r.hasNext()) {
            val name = File(r.nextName()).name // never trust path components
            File(dir, name).writeBytes(Base64.decode(r.nextString(), Base64.DEFAULT))
        }
        r.endObject()
    }
    r.endObject()
}

/** Import: writes only the files that imported records use, under their new names. */
private fun readFilesRemapped(
    r: JsonReader, ctx: Context, photoNames: Map<String, String>, iconNames: Map<String, String>, written: MutableList<File>
) {
    r.beginObject()
    while (r.hasNext()) {
        val group = r.nextName()
        val names = when (group) {
            "img", "docs" -> photoNames
            "icons" -> iconNames
            else -> { r.skipValue(); continue }
        }
        val dir = File(ctx.filesDir, group).apply { mkdirs() }
        r.beginObject()
        while (r.hasNext()) {
            val old = File(r.nextName()).name
            val data = r.nextString()
            val newName = names[old]
            if (newName != null) {
                val f = File(dir, newName)
                f.writeBytes(Base64.decode(data, Base64.DEFAULT))
                written.add(f)
            }
        }
        r.endObject()
    }
    r.endObject()
}
