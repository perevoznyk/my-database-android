package com.serhiy.mydb

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Tbl(val id: Long, val name: String, val color: Int, val icon: String = "") // color = ARGB, 0 = default; icon = file name in files/icons, "" = none
data class Fld(val id: Long, val name: String, val type: String, val opts: List<String> = emptyList()) // type: text | note | number | selection | image | date | link
/** Field definition used when creating/updating a table (id = null for a new field). opts are used by "selection" fields. */
data class FieldSpec(val id: Long?, val name: String, val type: String, val opts: List<String> = emptyList())
data class Rec(val id: Long, val values: Map<Long, String>)

class Db(ctx: Context) : SQLiteOpenHelper(ctx, "mydb.db", null, 5) {

    override fun onCreate(d: SQLiteDatabase) {
        d.execSQL("CREATE TABLE tbl(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, color INTEGER, icon TEXT)")
        d.execSQL("CREATE TABLE fld(id INTEGER PRIMARY KEY AUTOINCREMENT, tid INTEGER, name TEXT, type TEXT, pos INTEGER, opts TEXT)")
        d.execSQL("CREATE TABLE rec(id INTEGER PRIMARY KEY AUTOINCREMENT, tid INTEGER)")
        d.execSQL("CREATE TABLE cell(rid INTEGER, fid INTEGER, v TEXT, PRIMARY KEY(rid, fid))")
    }

    override fun onUpgrade(d: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) d.execSQL("ALTER TABLE tbl ADD COLUMN color INTEGER")
        if (o < 3) {
            d.execSQL("ALTER TABLE fld ADD COLUMN pos INTEGER")
            d.execSQL("UPDATE fld SET pos = id")
        }
        if (o < 4) d.execSQL("ALTER TABLE fld ADD COLUMN opts TEXT")
        if (o < 5) d.execSQL("ALTER TABLE tbl ADD COLUMN icon TEXT")
    }

    fun tables(): List<Tbl> =
        readableDatabase.rawQuery("SELECT id,name,color,icon FROM tbl ORDER BY name", null).use { c ->
            val l = ArrayList<Tbl>()
            while (c.moveToNext()) l.add(Tbl(c.getLong(0), c.getString(1), c.getInt(2), c.getString(3).orEmpty()))
            l
        }

    fun fields(tid: Long): List<Fld> =
        readableDatabase.rawQuery(
            "SELECT id,name,type,opts FROM fld WHERE tid=? ORDER BY pos, id", arrayOf(tid.toString())
        ).use { c ->
            val l = ArrayList<Fld>()
            while (c.moveToNext()) {
                val opts = c.getString(3)?.split("\n")?.filter { it.isNotBlank() } ?: emptyList()
                l.add(Fld(c.getLong(0), c.getString(1), c.getString(2), opts))
            }
            l
        }

    fun addTable(name: String, color: Int, icon: String, specs: List<FieldSpec>) {
        val d = writableDatabase
        d.beginTransaction()
        try {
            val tid = d.insert("tbl", null, ContentValues().apply { put("name", name); put("color", color); put("icon", icon) })
            specs.forEachIndexed { idx, f -> d.insert("fld", null, fieldValues(f, idx).apply { put("tid", tid) }) }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    private fun fieldValues(f: FieldSpec, pos: Int) = ContentValues().apply {
        put("name", f.name); put("type", f.type); put("pos", pos); put("opts", f.opts.joinToString("\n"))
    }

    /** Fields missing from specs are deleted together with their data. */
    fun updateTable(tid: Long, name: String, color: Int, icon: String, specs: List<FieldSpec>) {
        val d = writableDatabase
        d.beginTransaction()
        try {
            d.update("tbl", ContentValues().apply { put("name", name); put("color", color); put("icon", icon) }, "id=?", arrayOf(tid.toString()))
            val keep = specs.mapNotNull { it.id }
            for (f in this.fields(tid)) {
                if (f.id !in keep) {
                    d.execSQL("DELETE FROM cell WHERE fid=${f.id}")
                    d.execSQL("DELETE FROM fld WHERE id=${f.id}")
                }
            }
            specs.forEachIndexed { pos, f ->
                if (f.id == null) d.insert("fld", null, fieldValues(f, pos).apply { put("tid", tid) })
                else d.update("fld", fieldValues(f, pos), "id=?", arrayOf(f.id.toString()))
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    fun deleteTable(tid: Long) {
        val d = writableDatabase
        d.beginTransaction()
        try {
            d.execSQL("DELETE FROM cell WHERE rid IN (SELECT id FROM rec WHERE tid=$tid)")
            d.execSQL("DELETE FROM rec WHERE tid=$tid")
            d.execSQL("DELETE FROM fld WHERE tid=$tid")
            d.execSQL("DELETE FROM tbl WHERE id=$tid")
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    fun records(tid: Long): List<Rec> {
        val map = LinkedHashMap<Long, MutableMap<Long, String>>()
        readableDatabase.rawQuery(
            "SELECT id FROM rec WHERE tid=? ORDER BY id DESC", arrayOf(tid.toString())
        ).use { c -> while (c.moveToNext()) map[c.getLong(0)] = mutableMapOf() }
        readableDatabase.rawQuery(
            "SELECT x.rid,x.fid,x.v FROM cell x JOIN rec r ON r.id=x.rid WHERE r.tid=?",
            arrayOf(tid.toString())
        ).use { c ->
            while (c.moveToNext()) map[c.getLong(0)]?.put(c.getLong(1), c.getString(2) ?: "")
        }
        return map.map { Rec(it.key, it.value) }
    }

    fun saveRecord(tid: Long, rid: Long?, values: Map<Long, String>) {
        val d = writableDatabase
        d.beginTransaction()
        try {
            val id = rid ?: d.insert("rec", null, ContentValues().apply { put("tid", tid) })
            for ((fid, v) in values) {
                d.insertWithOnConflict("cell", null, ContentValues().apply {
                    put("rid", id); put("fid", fid); put("v", v)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    /** Creates a table whose fields are all Text (named after the CSV header) and fills it. Returns the new table id. */
    fun createTableFromCsv(name: String, headers: List<String>, rows: List<List<String>>): Long {
        val d = writableDatabase
        var tid = 0L
        d.beginTransaction()
        try {
            tid = d.insert("tbl", null, ContentValues().apply { put("name", name); put("color", 0) })
            val fids = headers.mapIndexed { idx, h ->
                d.insert("fld", null, ContentValues().apply {
                    put("tid", tid); put("name", h); put("type", "text"); put("pos", idx)
                })
            }
            insertRows(d, tid, fids, rows)
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
        return tid
    }

    /** fids[i] = field id for CSV column i (null = ignore the column). Returns the number of records added. */
    fun importCsvRows(tid: Long, fids: List<Long?>, rows: List<List<String>>): Int {
        val d = writableDatabase
        var n = 0
        d.beginTransaction()
        try {
            n = insertRows(d, tid, fids, rows)
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
        return n
    }

    private fun insertRows(d: SQLiteDatabase, tid: Long, fids: List<Long?>, rows: List<List<String>>): Int {
        var n = 0
        for (r in rows) {
            val rid = d.insert("rec", null, ContentValues().apply { put("tid", tid) })
            for ((i, fid) in fids.withIndex()) {
                val v = r.getOrNull(i).orEmpty()
                if (fid != null && v.isNotEmpty()) {
                    d.insertWithOnConflict("cell", null, ContentValues().apply {
                        put("rid", rid); put("fid", fid); put("v", v)
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
            n++
        }
        return n
    }

    fun deleteRecord(rid: Long) {
        val d = writableDatabase
        d.execSQL("DELETE FROM cell WHERE rid=$rid")
        d.execSQL("DELETE FROM rec WHERE id=$rid")
    }
}
