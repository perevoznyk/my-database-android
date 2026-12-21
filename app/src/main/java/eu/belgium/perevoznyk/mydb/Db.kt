package eu.belgium.perevoznyk.mydb

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Field types. Values are stored as plain text, only the editor and the form treat them differently. */
object FieldType {
    const val TEXT = "text"
    const val NOTE = "note"
    const val NUMBER = "number"
    const val SELECTION = "selection"
    const val IMAGE = "image"
    const val DATE = "date"
    const val TIME = "time" // stored as HH:mm (24 hours)
    const val BOOLEAN = "boolean" // shown as a checkbox; stored as "true" when checked, empty when not
    const val LINK = "link"

    val ALL = listOf(TEXT, NOTE, NUMBER, SELECTION, BOOLEAN, IMAGE, DATE, TIME, LINK)

    /** Types that hold plain text, so an existing field can be switched between them without losing data. */
    val TEXT_LIKE = setOf(TEXT, NOTE, NUMBER, SELECTION)

    fun label(type: String) = when (type) {
        IMAGE -> "Photo"
        BOOLEAN -> "Checkbox"
        else -> type.replaceFirstChar { it.uppercase() }
    }
}

/** color = ARGB (0 = default colour); icon = file name in files/icons ("" = none). */
data class Tbl(
    val id: Long, val name: String, val color: Int, val icon: String = "",
    val favorite: Boolean = false, val lastOpened: Long = 0 // lastOpened = epoch millis, 0 = never
)
data class Fld(val id: Long, val name: String, val type: String, val opts: List<String> = emptyList())

/** Field definition used when creating or updating a table (id = null for a new field). */
data class FieldSpec(val id: Long?, val name: String, val type: String, val opts: List<String> = emptyList())
data class Rec(val id: Long, val values: Map<Long, String>)

/** Small SQLite database: tables > fields, records > cells. Use [Db.get] to share one instance. */
class Db(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "mydb.db", null, 6) {

    companion object {
        @Volatile private var instance: Db? = null
        fun get(ctx: Context): Db = instance ?: synchronized(this) {
            instance ?: Db(ctx).also { instance = it }
        }
    }

    private inline fun <T> SQLiteDatabase.tx(block: SQLiteDatabase.() -> T): T {
        beginTransaction()
        try {
            val result = block()
            setTransactionSuccessful()
            return result
        } finally {
            endTransaction()
        }
    }

    // ---------- schema ----------

    override fun onCreate(d: SQLiteDatabase) {
        d.execSQL("CREATE TABLE tbl(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, color INTEGER, icon TEXT, favorite INTEGER DEFAULT 0, last_opened INTEGER DEFAULT 0)")
        d.execSQL("CREATE TABLE fld(id INTEGER PRIMARY KEY AUTOINCREMENT, tid INTEGER, name TEXT, type TEXT, pos INTEGER, opts TEXT)")
        d.execSQL("CREATE TABLE rec(id INTEGER PRIMARY KEY AUTOINCREMENT, tid INTEGER)")
        d.execSQL("CREATE TABLE cell(rid INTEGER, fid INTEGER, v TEXT, PRIMARY KEY(rid, fid))")
        createIndexes(d)
    }

    override fun onUpgrade(d: SQLiteDatabase, o: Int, n: Int) = ensureSchema(d)

    // Never crash because the stored database has a higher version number than this build.
    override fun onDowngrade(d: SQLiteDatabase, o: Int, n: Int) = ensureSchema(d)

    /** Adds anything missing from older versions (safe to run repeatedly). */
    private fun ensureSchema(d: SQLiteDatabase) {
        addColumn(d, "tbl", "color", "INTEGER")
        addColumn(d, "tbl", "icon", "TEXT")
        addColumn(d, "tbl", "favorite", "INTEGER DEFAULT 0")
        addColumn(d, "tbl", "last_opened", "INTEGER DEFAULT 0")
        val hadPos = hasColumn(d, "fld", "pos")
        addColumn(d, "fld", "pos", "INTEGER")
        if (!hadPos) d.execSQL("UPDATE fld SET pos = id")
        addColumn(d, "fld", "opts", "TEXT")
        createIndexes(d)
    }

    private fun createIndexes(d: SQLiteDatabase) {
        d.execSQL("CREATE INDEX IF NOT EXISTS idx_fld_tid ON fld(tid)")
        d.execSQL("CREATE INDEX IF NOT EXISTS idx_rec_tid ON rec(tid)")
        d.execSQL("CREATE INDEX IF NOT EXISTS idx_cell_fid ON cell(fid)")
    }

    private fun hasColumn(d: SQLiteDatabase, table: String, column: String): Boolean =
        d.rawQuery("PRAGMA table_info($table)", null).use { c ->
            var found = false
            while (c.moveToNext()) if (c.getString(1) == column) found = true
            found
        }

    private fun addColumn(d: SQLiteDatabase, table: String, column: String, type: String) {
        if (!hasColumn(d, table, column)) d.execSQL("ALTER TABLE $table ADD COLUMN $column $type")
    }

    // ---------- tables and fields ----------

    private val tblColumns = "id,name,color,icon,favorite,last_opened"

    private fun readTbl(c: android.database.Cursor) = Tbl(
        c.getLong(0), c.getString(1).orEmpty(), c.getInt(2), c.getString(3).orEmpty(), c.getInt(4) != 0, c.getLong(5)
    )

    fun tables(): List<Tbl> =
        readableDatabase.rawQuery("SELECT $tblColumns FROM tbl ORDER BY name COLLATE NOCASE", null).use { c ->
            val l = ArrayList<Tbl>()
            while (c.moveToNext()) l.add(readTbl(c))
            l
        }

    fun table(id: Long): Tbl? =
        readableDatabase.rawQuery("SELECT $tblColumns FROM tbl WHERE id=?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) readTbl(c) else null
        }

    fun setFavorite(id: Long, on: Boolean) {
        writableDatabase.execSQL("UPDATE tbl SET favorite=? WHERE id=?", arrayOf<Any>(if (on) 1 else 0, id))
    }

    /** Remembers that the table was opened just now (used for the "Recently opened" group). */
    fun markOpened(id: Long) {
        writableDatabase.execSQL("UPDATE tbl SET last_opened=? WHERE id=?", arrayOf<Any>(System.currentTimeMillis(), id))
    }

    fun fields(tid: Long): List<Fld> =
        readableDatabase.rawQuery(
            "SELECT id,name,type,opts FROM fld WHERE tid=? ORDER BY pos, id", arrayOf(tid.toString())
        ).use { c ->
            val l = ArrayList<Fld>()
            while (c.moveToNext()) {
                val opts = c.getString(3)?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()
                l.add(Fld(c.getLong(0), c.getString(1).orEmpty(), c.getString(2).orEmpty(), opts))
            }
            l
        }

    private fun fieldValues(f: FieldSpec, pos: Int) = ContentValues().apply {
        put("name", f.name); put("type", f.type); put("pos", pos); put("opts", f.opts.joinToString("\n"))
    }

    /** Creates a table and returns its id. */
    fun addTable(name: String, color: Int, icon: String, specs: List<FieldSpec>, favorite: Boolean = false): Long = writableDatabase.tx {
        val tid = insert("tbl", null, ContentValues().apply {
            put("name", name); put("color", color); put("icon", icon); put("favorite", if (favorite) 1 else 0)
        })
        specs.forEachIndexed { pos, f -> insert("fld", null, fieldValues(f, pos).apply { put("tid", tid) }) }
        tid
    }

    /**
     * Updates a table. Fields missing from [specs] are deleted together with their data.
     * Returns the names of photo files that are no longer used (the caller deletes the files).
     */
    fun updateTable(tid: Long, name: String, color: Int, icon: String, specs: List<FieldSpec>): List<String> {
        val old = fields(tid)
        return writableDatabase.tx {
            update("tbl", ContentValues().apply { put("name", name); put("color", color); put("icon", icon) }, "id=?", arrayOf(tid.toString()))
            val keep = specs.mapNotNull { it.id }.toSet()
            val orphans = ArrayList<String>()
            for (f in old) {
                if (f.id in keep) continue
                if (f.type == FieldType.IMAGE) {
                    rawQuery("SELECT v FROM cell WHERE fid=? AND v<>''", arrayOf(f.id.toString())).use { c ->
                        while (c.moveToNext()) orphans.add(c.getString(0))
                    }
                }
                execSQL("DELETE FROM cell WHERE fid=${f.id}")
                execSQL("DELETE FROM fld WHERE id=${f.id}")
            }
            specs.forEachIndexed { pos, f ->
                if (f.id == null) insert("fld", null, fieldValues(f, pos).apply { put("tid", tid) })
                else update("fld", fieldValues(f, pos), "id=?", arrayOf(f.id.toString()))
            }
            orphans
        }
    }

    /** Deletes a table with all its data. Returns the photo file names that belonged to it. */
    fun deleteTable(tid: Long): List<String> {
        val images = imageNames(tid, null)
        writableDatabase.tx {
            execSQL("DELETE FROM cell WHERE rid IN (SELECT id FROM rec WHERE tid=$tid)")
            execSQL("DELETE FROM rec WHERE tid=$tid")
            execSQL("DELETE FROM fld WHERE tid=$tid")
            execSQL("DELETE FROM tbl WHERE id=$tid")
        }
        return images
    }

    // ---------- records ----------

    fun records(tid: Long): List<Rec> {
        val map = LinkedHashMap<Long, MutableMap<Long, String>>()
        readableDatabase.rawQuery("SELECT id FROM rec WHERE tid=? ORDER BY id DESC", arrayOf(tid.toString())).use { c ->
            while (c.moveToNext()) map[c.getLong(0)] = mutableMapOf()
        }
        readableDatabase.rawQuery(
            "SELECT x.rid,x.fid,x.v FROM cell x JOIN rec r ON r.id=x.rid WHERE r.tid=?", arrayOf(tid.toString())
        ).use { c ->
            while (c.moveToNext()) map[c.getLong(0)]?.put(c.getLong(1), c.getString(2).orEmpty())
        }
        return map.map { Rec(it.key, it.value) }
    }

    /** Values of one record (field id to text). */
    fun recordValues(rid: Long): Map<Long, String> =
        readableDatabase.rawQuery("SELECT fid,v FROM cell WHERE rid=?", arrayOf(rid.toString())).use { c ->
            val m = HashMap<Long, String>()
            while (c.moveToNext()) m[c.getLong(0)] = c.getString(1).orEmpty()
            m
        }

    /** Inserts (rid = null) or updates a record. */
    fun saveRecord(tid: Long, rid: Long?, values: Map<Long, String>) {
        writableDatabase.tx {
            val id = rid ?: insert("rec", null, ContentValues().apply { put("tid", tid) })
            for ((fid, v) in values) {
                insertWithOnConflict("cell", null, ContentValues().apply {
                    put("rid", id); put("fid", fid); put("v", v)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
    }

    /** Deletes a record. Returns the photo file names that belonged to it. */
    fun deleteRecord(rid: Long): List<String> {
        val images = imageNames(null, rid)
        writableDatabase.tx {
            execSQL("DELETE FROM cell WHERE rid=$rid")
            execSQL("DELETE FROM rec WHERE id=$rid")
        }
        return images
    }

    /** Photo file names used by a whole table (rid = null) or by one record. */
    private fun imageNames(tid: Long?, rid: Long?): List<String> {
        val (where, arg) = if (rid != null) "x.rid=?" to rid else "r.tid=?" to tid
        return readableDatabase.rawQuery(
            "SELECT x.v FROM cell x JOIN fld f ON f.id=x.fid JOIN rec r ON r.id=x.rid " +
                "WHERE f.type='${FieldType.IMAGE}' AND x.v<>'' AND $where", arrayOf(arg.toString())
        ).use { c ->
            val l = ArrayList<String>()
            while (c.moveToNext()) l.add(c.getString(0))
            l
        }
    }

    // ---------- backup / restore support ----------

    /** Runs [block] in one transaction; everything is rolled back if it throws. */
    fun <T> runInTransaction(block: () -> T): T = writableDatabase.tx { block() }

    /** Deletes every table, field and record (call inside [runInTransaction] when restoring). */
    fun deleteAllData() {
        writableDatabase.execSQL("DELETE FROM cell")
        writableDatabase.execSQL("DELETE FROM rec")
        writableDatabase.execSQL("DELETE FROM fld")
        writableDatabase.execSQL("DELETE FROM tbl")
    }

    // ---------- CSV import ----------

    /** Creates a table whose fields are all Text (named after the CSV header) and fills it. Returns the new table id. */
    fun createTableFromCsv(name: String, headers: List<String>, rows: List<List<String>>): Long = writableDatabase.tx {
        val tid = insert("tbl", null, ContentValues().apply { put("name", name); put("color", 0); put("icon", "") })
        val fids = headers.mapIndexed { pos, h ->
            insert("fld", null, ContentValues().apply {
                put("tid", tid); put("name", h); put("type", FieldType.TEXT); put("pos", pos)
            })
        }
        insertRows(tid, fids, rows)
        tid
    }

    /** fids[i] = field id for CSV column i (null = ignore the column). Returns the number of records added. */
    fun importCsvRows(tid: Long, fids: List<Long?>, rows: List<List<String>>): Int =
        writableDatabase.tx { insertRows(tid, fids, rows) }

    private fun SQLiteDatabase.insertRows(tid: Long, fids: List<Long?>, rows: List<List<String>>): Int {
        var n = 0
        for (r in rows) {
            val rid = insert("rec", null, ContentValues().apply { put("tid", tid) })
            for ((i, fid) in fids.withIndex()) {
                val v = r.getOrNull(i).orEmpty()
                if (fid != null && v.isNotEmpty()) {
                    insertWithOnConflict("cell", null, ContentValues().apply {
                        put("rid", rid); put("fid", fid); put("v", v)
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            n++
        }
        return n
    }
}
