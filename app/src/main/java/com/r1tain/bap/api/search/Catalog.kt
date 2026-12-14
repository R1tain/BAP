package com.r1tain.bap.api.search

import com.r1tain.bap.api.client.BiliClient
import com.r1tain.bap.api.model.*
import com.r1tain.bap.api.resolver.Target
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONArray?.objects() = (0 until (this?.length() ?: 0)).mapNotNull { this?.optJSONObject(it) }

internal class Catalog(private val client: BiliClient) {
    suspend fun browse(target: Target, page: Int): Listing {
        if (page <= 0) throw ApiException(Problem.INPUT)
        val pn = page.toString()
        fun paging(size: Int) = mapOf("pn" to pn, "ps" to size.toString())
        return when (target) {
            is Target.Video -> parts(target)
            is Target.Search -> {
                val data = client.get("/x/web-interface/wbi/search/type", mapOf(
                    "search_type" to "video", "keyword" to target.keyword, "page" to pn,
                ), signed = true)
                results(data.optJSONArray("result"), page < data.getInt("numPages"))
            }
            is Target.Uploader -> {
                val data = client.get("/x/space/wbi/arc/search",
                    paging(30) + mapOf("mid" to target.mid.toString(), "keyword" to ""), signed = true)
                results(data.getJSONObject("list").optJSONArray("vlist"),
                    page * 30L < data.getJSONObject("page").getLong("count"))
            }
            is Target.Series -> {
                val data = client.get("/x/series/archives",
                    paging(20) + mapOf("mid" to target.mid.toString(), "series_id" to target.id.toString()))
                results(data.optJSONArray("archives"), page * 20L < data.getJSONObject("page").getLong("total"))
            }
            is Target.Season -> {
                val data = client.get("/x/space/fav/season/list", paging(20) + ("season_id" to target.id.toString()))
                results(data.optJSONArray("medias"), page * 20L < data.getJSONObject("info").getLong("media_count"))
                    .copy(title = data.getJSONObject("info").optString("title"))
            }
            is Target.Favorite -> {
                val data = client.get("/x/v3/fav/resource/list", paging(40) + ("media_id" to target.id.toString()))
                results(data.optJSONArray("medias"), data.optBoolean("has_more"))
            }
        }
    }

    private fun results(items: JSONArray?, more: Boolean): Listing.Results {
        val videos = items.objects().filter {
            it.optString("type") != "ketang" && it.optString("bvid").isNotBlank()
        }.map(::video)
        return Listing.Results(videos, more)
    }

    private fun video(item: JSONObject): Video {
        val title = item.getString("title").replace(Regex("</?em[^>]*>"), "")
            .replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        val cover = item.optString("pic").ifEmpty { item.optString("cover") }
        val author = item.optJSONObject("owner")?.optString("name")
            ?: item.optJSONObject("upper")?.optString("name") ?: item.optString("author")
        return Video(item.getString("bvid"), title, when {
            cover.startsWith("//") -> "https:$cover"
            else -> cover.replaceFirst("http://", "https://")
        }, author, item.optJSONObject("owner")?.optLong("mid") ?: item.optJSONObject("upper")?.optLong("mid")
            ?: item.optLong("mid", item.optLong("upMid")),
            item.optLong("season_id").takeIf { it > 0 } ?: item.optJSONObject("ugc_season")?.optLong("id") ?: 0)
    }

    suspend fun parts(target: Target.Video, hint: Video? = null): Listing.Parts {
        val data = try {
            client.get("/x/web-interface/view", mapOf("bvid" to target.bvid))
        } catch (e: ApiException) {
            if (e.problem != Problem.HTTP || e.code != 412) throw e
            null
        }
        val pages = data?.getJSONArray("pages") ?: client.pages(target.bvid)
        val video = data?.let(::video) ?: hint ?: Video(target.bvid, target.bvid, "", "")
        if (video.bvid != target.bvid) throw ApiException(Problem.FORMAT)
        val tracks = tracks(video, pages)
        val index = tracks.indexOfFirst { it.page == target.page }
        if (index < 0) throw ApiException(Problem.INPUT)
        return Listing.Parts(tracks, index)
    }

    fun tracks(video: Video, pages: JSONArray): List<Track> {
        if (pages.length() == 0) throw ApiException(Problem.FORMAT)
        return pages.objects().map {
            val cid = it.getLong("cid")
            if (cid <= 0) throw ApiException(Problem.FORMAT)
            Track(video, cid, it.getInt("page"), it.optString("part"), it.optLong("duration") * 1000)
        }
    }
}
