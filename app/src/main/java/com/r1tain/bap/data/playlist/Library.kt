package com.r1tain.bap.data.playlist

import android.database.sqlite.SQLiteDatabase
import com.r1tain.bap.api.model.Track
import com.r1tain.bap.data.progress.CheckpointCodec
import com.r1tain.bap.player.model.Checkpoint
import com.r1tain.bap.player.model.Queue

data class Library(val lists: Map<String, List<Track>> = emptyMap(), val history: List<Track> = emptyList())

internal object LibraryTables {
    fun create(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE playlist(name TEXT PRIMARY KEY)")
        db.execSQL("CREATE TABLE playlist_item(name TEXT, ordinal INTEGER, track TEXT NOT NULL, PRIMARY KEY(name, ordinal))")
        db.execSQL("CREATE TABLE playback_history(media_id TEXT UNIQUE, track TEXT NOT NULL)")
    }

    private fun encode(track: Track) = CheckpointCodec.encode(Checkpoint(Queue(listOf(track), 0), 0, 1f, 30280))

    fun record(db: SQLiteDatabase, track: Track) {
        db.execSQL("INSERT OR REPLACE INTO playback_history VALUES(?,?)", arrayOf(track.id, encode(track)))
    }

    fun read(db: SQLiteDatabase): Library {
        val lists = linkedMapOf<String, MutableList<Track>>()
        db.rawQuery("SELECT name,track FROM playlist LEFT JOIN playlist_item USING(name) ORDER BY playlist.rowid,ordinal", null).use {
            while (it.moveToNext()) {
                val list = lists.getOrPut(it.getString(0)) { mutableListOf() }
                if (!it.isNull(1)) list.add(CheckpointCodec.decode(it.getString(1)).queue.current)
            }
        }
        val history = mutableListOf<Track>()
        db.rawQuery("SELECT track FROM playback_history ORDER BY rowid DESC LIMIT 100", null).use {
            while (it.moveToNext()) history.add(CheckpointCodec.decode(it.getString(0)).queue.current)
        }
        return Library(lists, history)
    }

    fun restore(db: SQLiteDatabase, incoming: Playlists): Pair<Library, PlaylistBackup.Merge> {
        db.beginTransaction()
        try {
            val local = read(db)
            val merged = PlaylistBackup.merge(local.lists, incoming)
            for (name in incoming.keys) {
                val tracks = merged.lists.getValue(name)
                val existing = local.lists[name]
                if (existing == null) db.execSQL("INSERT INTO playlist VALUES(?)", arrayOf(name))
                insertTracks(db, name, tracks, existing?.size ?: 0)
            }
            db.setTransactionSuccessful()
            return local.copy(lists = merged.lists) to merged
        } finally {
            db.endTransaction()
        }
    }

    private fun insertTracks(db: SQLiteDatabase, name: String, tracks: List<Track>, start: Int = 0) {
        for (index in start until tracks.size) {
            db.execSQL("INSERT INTO playlist_item VALUES(?,?,?)", arrayOf(name, index, encode(tracks[index])))
        }
    }

    fun replace(db: SQLiteDatabase, name: String, tracks: List<Track>?) {
        require(name.isNotBlank())
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM playlist_item WHERE name=?", arrayOf(name))
            if (tracks == null) {
                db.execSQL("DELETE FROM playlist WHERE name=?", arrayOf(name))
            } else {
                db.execSQL("INSERT OR IGNORE INTO playlist VALUES(?)", arrayOf(name))
                insertTracks(db, name, tracks)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
