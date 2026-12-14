package com.r1tain.bap.api.resolver

import com.r1tain.bap.api.cdn.Cdn
import com.r1tain.bap.api.client.BiliClient
import com.r1tain.bap.api.model.*
import com.r1tain.bap.api.search.objects
import org.json.JSONObject

internal class Streams(
    private val client: BiliClient,
    private val supported: (String) -> Boolean = { AudioDecoders.supports(it) },
) {
    suspend fun resolve(track: Track, quality: Int): Audio {
        val data = client.get("/x/player/wbi/playurl", mapOf(
            "bvid" to track.video.bvid, "cid" to track.cid.toString(), "qlt" to quality.toString(),
            "fnval" to "4048", "fnver" to "0", "fourk" to "1", "voice_balance" to "1",
        ), signed = true)
        return choose(data, quality)
    }

    internal fun choose(data: JSONObject, quality: Int): Audio {
        val dash = data.optJSONObject("dash")
        val normal = dash?.optJSONArray("audio").objects().mapNotNull { stream(it) }
        val extra = dash?.optJSONObject("dolby")?.optJSONArray("audio").objects().mapNotNull { stream(it, premium = true) } +
            listOfNotNull(dash?.optJSONObject("flac")?.optJSONObject("audio")?.let { stream(it, premium = true) })
        val all = normal + extra
        val selected = all.firstOrNull { it.quality == quality }
            ?: normal.filter { it.quality <= quality }.maxByOrNull { it.quality }
            ?: normal.minByOrNull { it.quality }
            ?: extra.firstOrNull()
            ?: data.optJSONArray("durl").objects().singleOrNull()?.let { stream(it, 0) }
            ?: throw ApiException(Problem.NO_AUDIO)
        return Audio(selected, all.map { it.quality }.distinct().ifEmpty { listOf(0) })
    }

    private fun stream(item: JSONObject, quality: Int = item.optInt("id", -1), premium: Boolean = false): Stream? {
        if (quality < 0) return null
        val codec = item.optString("codecs").trim().lowercase()
        val mime = audioMime(codec, quality)
        if (mime != null && !supported(mime)) return null
        if (mime == null && (premium || quality == 30250 || quality == 30251)) return null
        val backups = item.optJSONArray("backupUrl") ?: item.optJSONArray("backup_url")
        val urls = Cdn.order(buildList {
            add(item.optString("baseUrl"))
            add(item.optString("base_url"))
            add(item.optString("url"))
            if (backups != null) for (i in 0 until backups.length()) add(backups.optString(i))
        })
        return if (urls.isEmpty()) null else Stream(quality, item.optLong("bandwidth"), urls, codec.ifEmpty { mime.orEmpty() })
    }
}
