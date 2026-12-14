package com.r1tain.bap

import com.r1tain.bap.api.model.Track
import com.r1tain.bap.api.model.Video
import com.r1tain.bap.data.playlist.PlaylistBackup
import com.r1tain.bap.data.playlist.appendUnique
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlaylistBackupTest {
    private val video = Video("BV1fK4y1t7hj", "标题", "https://i.example/cover", "作者", 123, 456)
    private val one = Track(video, 196018899L, 1, "第一首", 14_400_000)
    private val two = Track(video.copy(mid = 0, seasonId = 0), 196018900L, 2, "", 0)
    private val lists = linkedMapOf("收藏" to listOf(one, two), "空歌单" to emptyList())
    private val json = PlaylistBackup.encode(lists)

    @Test fun roundTripPreservesOrderAndEmptyLists() {
        val decoded = PlaylistBackup.decode(json)
        assertEquals(lists, decoded)
        assertEquals(lists.keys.toList(), decoded.keys.toList())
        assertTrue(PlaylistBackup.decode(PlaylistBackup.encode(emptyMap())).isEmpty())
    }

    @Test fun rejectsDamagedAndUnsupportedDocuments() {
        for (bad in listOf("{", "[]", "{}", json + "x", json.dropLast(1),
            JSONObject(json).put("version", 2).toString(), json.replace("空歌单", "收藏"),
            json.replace("收藏", "  "), json.replace("tracks", "songs"))) {
            assertThrows(IllegalArgumentException::class.java) { PlaylistBackup.decode(bad) }
        }
    }

    @Test fun rejectsMissingOrInvalidTrackFields() {
        for ((key, value) in listOf("bv" to "bad", "title" to 3, "part" to false, "cover" to null,
            "author" to JSONObject.NULL, "page" to 0, "page" to 4294967297L, "cid" to -1,
            "duration" to 0.5, "cid" to "123", "mid" to -2, "season" to "42")) {
            val root = JSONObject(json)
            root.getJSONArray("playlists").getJSONObject(0).getJSONArray("tracks").getJSONObject(1).put(key, value)
            assertThrows(IllegalArgumentException::class.java) { PlaylistBackup.decode(root.toString()) }
        }
    }

    @Test fun batchAddKeepsFirstVersionOfEachId() {
        val newer = one.copy(part = "改名")
        assertEquals(listOf(two, one), listOf(two).appendUnique(listOf(one, two, newer, one)))
        assertEquals(listOf(newer), emptyList<Track>().appendUnique(listOf(newer, one)))
    }

    @Test fun mergeKeepsLocalOrderAndCountsOnlyNewTracks() {
        val local = mapOf("原有" to listOf(one), "收藏" to listOf(two))
        val incoming = lists + ("新增" to listOf(two, two, one))
        val result = PlaylistBackup.merge(local, incoming)
        assertEquals(3, result.imported)
        assertEquals(3, result.added)
        assertEquals(listOf("原有", "收藏", "空歌单", "新增"), result.lists.keys.toList())
        assertEquals(listOf(one), result.lists["原有"])
        assertEquals(listOf(two, one), result.lists["收藏"])
        assertEquals(listOf(two, one), result.lists["新增"])
        assertEquals(0, PlaylistBackup.merge(result.lists, incoming).added)
    }
}
