package com.phataklive.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.IOException

/**
 * The rail database shipped in assets/phatak.db. It is unpacked and opened by the first query, so never on the
 * screen thread; a half-written or damaged copy is thrown away and unpacked again instead of breaking the app.
 */
class AssetSql(context: Context) : Sql {
    private val app = context.applicationContext

    // a failed open is not remembered: the next query tries again (for example after storage was freed)
    private val db: SQLiteDatabase by lazy { open() }

    override fun <T : Any> query(sql: String, vararg args: String, row: (Row) -> T?): List<T> =
        db.rawQuery(sql, args).use { c ->
            val r = CursorRow(c)
            val out = ArrayList<T>()
            while (c.moveToNext()) row(r)?.let { out += it }
            out
        }

    private class CursorRow(private val c: Cursor) : Row {
        override fun str(i: Int): String = c.getString(i)
        override fun int(i: Int) = c.getInt(i)
        override fun dbl(i: Int) = c.getDouble(i)
        override fun isNull(i: Int) = c.isNull(i)
    }

    private fun open(): SQLiteDatabase {
        val file = File(app.filesDir, "phatak-v$VERSION.db")
        app.filesDir.listFiles()?.filter { it.name.startsWith("phatak") && !it.name.startsWith(file.name) }?.forEach { it.delete() }
        if (file.exists()) runCatching { return openChecked(file) }.onFailure { file.delete() }
        unpack(file)
        return openChecked(file)
    }

    private fun unpack(file: File) {
        val tmp = File(app.filesDir, "phatak.tmp")
        app.assets.open(ASSET).use { input ->
            tmp.outputStream().use { out -> input.copyTo(out); out.fd.sync() }
        }
        if (!tmp.renameTo(file)) throw IOException("could not unpack the rail database")
    }

    private fun openChecked(file: File): SQLiteDatabase {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val schema = db.rawQuery("select v from meta where k = 'schema'", null).use { if (it.moveToFirst()) it.getString(0) else null }
            check(schema == "$VERSION") { "rail database schema $schema" }
            return db
        } catch (e: Exception) {
            db.close()
            throw e
        }
    }

    private companion object {
        const val ASSET = "phatak.db"
        /** same number as meta.schema in the file: raise both when the data changes */
        const val VERSION = 2
    }
}
