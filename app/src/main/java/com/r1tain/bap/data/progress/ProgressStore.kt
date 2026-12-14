package com.r1tain.bap.data.progress

import android.content.Context
import com.r1tain.bap.data.playlist.LibraryTables
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.r1tain.bap.api.model.Track
import com.r1tain.bap.api.model.Video
import com.r1tain.bap.player.model.*
import org.json.JSONArray
import org.json.JSONObject

internal object CheckpointCodec {
    fun encodeTrack(track: Track): JSONObject = JSONObject()
        .put("bv", track.video.bvid).put("title", track.video.title)
        .put("cover", track.video.cover).put("author", track.video.author)
        .put("cid", track.cid).put("page", track.page).put("part", track.part)
        .put("duration", track.durationMs).apply {
            if (track.video.mid > 0) put("mid", track.video.mid)
            if (track.video.seasonId > 0) put("season", track.video.seasonId)
        }

    fun decodeTrack(item: JSONObject): Track {
        val video = Video(item.getString("bv"), item.getString("title"), item.getString("cover"),
            item.getString("author"), item.optLong("mid"), item.optLong("season"))
        return Track(video, item.getLong("cid"), item.getInt("page"), item.getString("part"), item.getLong("duration"))
    }

    fun encode(snapshot: Checkpoint): String {
        val tracks = JSONArray()
        snapshot.queue.tracks.forEach { tracks.put(encodeTrack(it)) }
        return JSONObject().put("tracks", tracks).put("index", snapshot.queue.index)
            .put("mode", snapshot.queue.mode.name).put("position", snapshot.position)
            .put("speed", snapshot.speed.toDouble()).put("quality", snapshot.quality).toString()
    }

    fun decode(text: String): Checkpoint {
        val json = JSONObject(text)
        val items = json.getJSONArray("tracks")
        val tracks = List(items.length()) { decodeTrack(items.getJSONObject(it)) }
        val queue = Queue(tracks, json.getInt("index"), Mode.valueOf(json.getString("mode")))
        require(queue.current.cid > 0 && queue.current.video.bvid.matches(Regex("BV[a-zA-Z0-9]{10}")))
        return Checkpoint(queue, json.getLong("position").coerceAtLeast(0),
            json.getDouble("speed").toFloat().coerceIn(0.5f, 3f), json.getInt("quality"))
    }
}

internal class ProgressStore(context: Context) : SQLiteOpenHelper(context, "bap.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE playback_progress(media_id TEXT PRIMARY KEY, position INTEGER NOT NULL)")
        LibraryTables.create(db)
        db.execSQL("CREATE TABLE settings(name TEXT PRIMARY KEY, value TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        require(oldVersion == 1 && newVersion == 2)
        LibraryTables.create(db)
    }

    val searches = SearchHistoryStore(
        read = {
            readableDatabase.rawQuery("SELECT value FROM settings WHERE name='search_history'", null)
                .use { if (it.moveToFirst()) it.getString(0) else null }
        },
        write = { value ->
            writableDatabase.execSQL("INSERT OR REPLACE INTO settings VALUES('search_history',?)", arrayOf(value))
        },
    )

    fun clearSession() = writableDatabase.delete("settings", "name='session'", null)

    fun load(): Checkpoint? = readableDatabase.rawQuery(
        "SELECT value FROM settings WHERE name='session'", null,
    ).use { if (it.moveToFirst()) CheckpointCodec.decode(it.getString(0)) else null }

    fun position(id: String): Long = readableDatabase.rawQuery(
        "SELECT position FROM playback_progress WHERE media_id=?", arrayOf(id),
    ).use { if (it.moveToFirst()) it.getLong(0) else 0 }

    fun save(snapshot: Checkpoint) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR REPLACE INTO playback_progress VALUES(?,?)",
                arrayOf(snapshot.queue.current.id, snapshot.position))
            db.execSQL("INSERT OR REPLACE INTO settings VALUES('session',?)",
                arrayOf(CheckpointCodec.encode(snapshot)))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
