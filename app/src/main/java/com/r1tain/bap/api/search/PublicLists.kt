package com.r1tain.bap.api.search

import com.r1tain.bap.api.client.BiliClient
import com.r1tain.bap.api.model.*
import com.r1tain.bap.api.resolver.Target
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class PublicLists(private val client: BiliClient, private val catalog: Catalog) {
    suspend fun directory(mid: Long, page: Int): Listing.Directory {
        val data = client.get("/x/polymer/web-space/seasons_series_list", mapOf(
            "mid" to mid.toString(), "page_num" to page.toString(), "page_size" to "20"
        ), signed = true).getJSONObject("items_lists")
        fun read(series: Boolean): List<PublicList> {
            val key = if (series) "series" else "seasons"
            return data.optJSONArray("${key}_list").objects().map { item ->
                val meta = item.getJSONObject("meta")
                PublicList(meta.getLong(if (series) "series_id" else "season_id"), mid,
                    meta.optString("title").ifBlank { meta.getString("name") }, series, meta.getInt("total"),
                    item.optJSONArray("archives").objects().map { it.optString("bvid") })
            }
        }
        return Listing.Directory(mid, read(false) + read(true), page * 20L < data.getJSONObject("page").getLong("total"))
    }

    suspend fun full(info: PublicList): VideoList {
        val target = if (info.series) Target.Series(info.id, info.mid) else Target.Season(info.id)
        val videos = linkedMapOf<String, Video>()
        var page = 1
        var title = info.title
        do {
            currentCoroutineContext().ensureActive()
            val result = catalog.browse(target, page++) as Listing.Results
            if (result.title.isNotBlank()) title = result.title
            val before = videos.size
            result.videos.forEach { videos.putIfAbsent(it.bvid, it) }
            if (result.more && before == videos.size) throw ApiException(Problem.FORMAT)
        } while (result.more)
        return VideoList(info.copy(title = title, count = videos.size), videos.values.toList())
    }

    suspend fun metadata(original: Video): Video {
        return if (original.mid > 0 || original.seasonId > 0) original else {
            val result = catalog.browse(Target.Search(original.bvid), 1) as Listing.Results
            result.videos.firstOrNull { it.bvid == original.bvid && it.mid > 0 } ?: original
        }
    }

    suspend fun related(video: Video): VideoList? {
        if (video.seasonId > 0) {
            val list = full(PublicList(video.seasonId, video.mid, "视频合集", false, 0))
            if (list.videos.any { it.bvid == video.bvid }) return list
        }
        if (video.mid <= 0) return null
        // 空间只给出最近几条预览。标题相近仅用于缩小候选范围，必须在完整列表中找到同一个 BV。
        val options = directory(video.mid, 1).lists
        val candidates = options.sortedByDescending { it.score(video) }.filter { it.score(video) > 0 }
        for (info in candidates.take(2)) {
            val list = full(info)
            if (list.videos.any { it.bvid == video.bvid }) return list
        }
        return null
    }

    private fun PublicList.score(video: Video): Int {
        if (video.bvid in previews) return Int.MAX_VALUE
        val text = title.removePrefix("合集·")
        return Regex("""[\p{L}\p{N}]{3,}""").findAll(text)
            .map { it.value }.filter { it in video.title }.maxOfOrNull { it.length } ?: 0
    }
}
