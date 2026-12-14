package com.r1tain.bap.data.playlist

import com.r1tain.bap.api.model.Track
import com.r1tain.bap.data.progress.CheckpointCodec
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

internal typealias Playlists = Map<String, List<Track>>

internal fun List<Track>.appendUnique(incoming: List<Track>): List<Track> {
    val ids = mapTo(hashSetOf()) { it.id }
    return this + incoming.filter { ids.add(it.id) }
}

internal object PlaylistBackup {
    data class Merge(val lists: Playlists, val imported: Int, val added: Int)

    fun merge(local: Playlists, incoming: Playlists): Merge {
        val result = local.toMutableMap()
        var added = 0
        for ((name, tracks) in incoming) {
            val current = local[name].orEmpty()
            val merged = current.appendUnique(tracks)
            added += merged.size - current.size
            result[name] = merged
        }
        return Merge(result, incoming.size, added)
    }

    fun encode(lists: Playlists): String {
        val playlists = JSONArray()
        for ((name, items) in lists) {
            val tracks = JSONArray()
            items.forEach { tracks.put(CheckpointCodec.encodeTrack(it)) }
            playlists.put(JSONObject().put("name", name).put("tracks", tracks))
        }
        return JSONObject().put("version", 1).put("playlists", playlists).toString()
    }

    fun decode(text: String): Playlists = try {
        val input = JSONTokener(text)
        val root = input.nextValue()
        require(root is JSONObject && input.nextClean() == '\u0000') { "备份必须是单个 JSON 对象" }
        require(root.get("version") == 1) { "不支持的歌单备份版本" }
        val playlists = root.getJSONArray("playlists")
        val result = linkedMapOf<String, List<Track>>()
        for (i in 0 until playlists.length()) {
            val list = playlists.getJSONObject(i)
            val name = list.get("name")
            require(name is String && name.isNotBlank() && name.length <= 60 && name !in result) { "歌单名无效或重复" }
            val tracks = list.getJSONArray("tracks")
            result[name] = List(tracks.length()) { decodeTrack(tracks.getJSONObject(it)) }
        }
        result
    } catch (e: JSONException) {
        throw IllegalArgumentException("歌单备份文件格式无效", e)
    }

    private val bvid = Regex("BV[a-zA-Z0-9]{10}")

    private fun decodeTrack(item: JSONObject): Track {
        // Android 的 getString 和 getLong 会自动转换类型，先校验原始值。
        for (key in listOf("bv", "title", "cover", "author", "part")) {
            require(item.get(key) is String) { "曲目字段 $key 必须是字符串" }
        }
        for (key in listOf("cid", "page", "duration", "mid", "season")) {
            if ((key == "mid" || key == "season") && !item.has(key)) continue
            val number = item.get(key)
            require(number is Int || number is Long) { "曲目字段 $key 必须是整数" }
            val value = (number as Number).toLong()
            require(when (key) {
                "page" -> value in 1..Int.MAX_VALUE.toLong()
                "cid" -> value > 0
                else -> value >= 0
            }) { "曲目字段 $key 超出范围" }
        }
        val track = CheckpointCodec.decodeTrack(item)
        require(bvid.matches(track.video.bvid) && track.video.title.isNotBlank()) { "视频编号或标题无效" }
        return track
    }
}
