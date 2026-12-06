package com.isixs.paceon.audio

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONObject

/** Durable local outbox. Backend playback-event upload contract is separate. */
class VoicePlaybackJournal(context: Context) : SQLiteOpenHelper(context, "voice-playback.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE playback (event_key TEXT PRIMARY KEY, payload TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    fun contains(key: String): Boolean = readableDatabase.rawQuery("SELECT 1 FROM playback WHERE event_key=?", arrayOf(key)).use { it.moveToFirst() }
    fun record(key: String, sessionId: String, trigger: String, type: String, reason: String?, played: List<String>) {
        val payload = JSONObject().put("schemaVersion", 3).put("voicePackVersion", com.isixs.paceon.BuildConfig.VOICE_PACK_VERSION)
            .put("clientRunId", sessionId).put("triggerType", trigger).put("type", type)
            .put("reason", reason ?: JSONObject.NULL).put("playedClipIds", org.json.JSONArray(played))
            .put("occurredAt", System.currentTimeMillis())
        writableDatabase.execSQL("INSERT OR REPLACE INTO playback(event_key,payload) VALUES (?,?)", arrayOf(key, payload.toString()))
    }
}
