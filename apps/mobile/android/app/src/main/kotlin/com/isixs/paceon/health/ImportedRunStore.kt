package com.isixs.paceon.health

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

/** Separate from live watch sessions and their upload queue. */
class ImportedRunStore(context: Context, databaseName: String = "health-imports.db") : SQLiteOpenHelper(context, databaseName, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE runs (id TEXT PRIMARY KEY, started_at INTEGER NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE TABLE sync_state (id INTEGER PRIMARY KEY, synced_at INTEGER NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun all(): List<String> = readableDatabase.rawQuery("SELECT body FROM runs ORDER BY started_at DESC", null).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    fun lastSync(): Long? = readableDatabase.rawQuery("SELECT synced_at FROM sync_state WHERE id=1", null).use {
        if (it.moveToFirst()) it.getLong(0) else null
    }

    /** Merge successful reads; absence in a provider response is not evidence of deletion. */
    fun mergeWindow(start: Long, end: Long, runs: List<JSONObject>, syncedAt: Long): Map<String, Int> {
        require(start < end)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = db.rawQuery("SELECT id, body FROM runs", null).use { cursor ->
                buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getString(1)) }
            }
            val incoming = runs.associateBy { it.getString("id") }
            for ((id, run) in incoming) {
                require(run.getLong("startedAt") in start until end)
                val values = ContentValues().apply {
                    put("id", id)
                    put("started_at", run.getLong("startedAt"))
                    put("body", run.toString())
                }
                check(db.insertWithOnConflict("runs", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
            }
            db.execSQL("INSERT OR REPLACE INTO sync_state(id, synced_at) VALUES(1, ?)", arrayOf(syncedAt))
            db.setTransactionSuccessful()
            return mapOf("added" to incoming.keys.count { it !in existing },
                "updated" to incoming.keys.count { it in existing }, "removed" to 0, "read" to incoming.size)
        } finally { db.endTransaction() }
    }

    fun clear() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("runs", null, null)
            db.delete("sync_state", null, null)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}
