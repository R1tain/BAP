package com.r1tain.bap.api.resolver

import com.r1tain.bap.api.client.Transport
import com.r1tain.bap.api.model.ApiException
import com.r1tain.bap.api.model.Problem
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal sealed interface Target {
    data class Video(val bvid: String, val page: Int) : Target
    data class Search(val keyword: String) : Target
    data class Uploader(val mid: Long) : Target
    data class Season(val id: Long) : Target
    data class Series(val id: Long, val mid: Long) : Target
    data class Favorite(val id: Long) : Target
}

internal class Links(private val transport: Transport) {
    private val shortHosts = listOf("b23.tv", "bili2233.cn", "bili.im")
    private val international = listOf("bilibili.tv", "biliintl.com")
    private val link = Regex("""(?i)https?://[^\s<>"'，。！？；：）》】\]]+|(?:^|\s)(?:[a-z0-9-]+\.)*(?:bilibili\.com|bilibili\.tv|biliintl\.com|b23\.tv|bili2233\.cn|bili\.im)/[^\s<>"'，。！？；：）》】\]]+""")
    private val id = Regex("""(?i)(?<![a-z0-9])(bv[a-z0-9]{10}|av\d+)(?![a-z0-9])""")
    private fun invalid(): Nothing = throw ApiException(Problem.INPUT)
    private fun String.number() = toLongOrNull()?.takeIf { it > 0 } ?: invalid()

    suspend fun resolve(raw: String): Target {
        val query = raw.trim().ifBlank { invalid() }
        val text = link.find(query)?.value?.trim()?.trimEnd(')', ',', '.', ';', '!', '?')
            ?: return video(query, 1) ?: Target.Search(query)
        var url = (if ("://" in text) text else "https://$text").toHttpUrlOrNull() ?: invalid()
        repeat(5) {
            fun matches(domain: String) = url.host == domain || url.host.endsWith(".$domain")
            if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.port !in listOf(80, 443)) invalid()
            if (matches("bilibili.com") || international.any(::matches)) {
                return parse(url, international.any(::matches))
            }
            if (!shortHosts.any(::matches)) invalid()
            val reply = transport.get(url.newBuilder().scheme("https").port(443).build())
            val destination = reply.location ?: htmlTarget(reply.text) ?: invalid()
            url = url.resolve(destination) ?: invalid()
        }
        invalid()
    }

    private fun htmlTarget(html: String): String? {
        val tag = Regex("""(?i)<(?:link|meta)\b[^>]*(?:canonical|og:url)[^>]*>|<a\b[^>]*>\s*Found\s*</a>""")
            .find(html)?.value ?: return null
        return Regex("""(?i)\b(?:href|content)=["']([^"']+)["']""").find(tag)
            ?.groupValues?.get(1)?.replace("&amp;", "&")
    }

    private fun parse(url: HttpUrl, intl: Boolean): Target {
        url.queryParameter("fid")?.number()?.let { fid ->
            return when (url.queryParameter("ctype")) {
                "21" -> Target.Season(fid)
                "11", null -> Target.Favorite(fid)
                else -> invalid()
            }
        }
        val path = url.pathSegments.filter { it.isNotEmpty() }
        if (url.host == "space.bilibili.com") {
            val mid = path.firstOrNull()?.number() ?: invalid()
            if (path.getOrNull(1) != "lists" || path.size < 3) return Target.Uploader(mid)
            val collection = path[2].number()
            return if (url.queryParameter("type") == "series") Target.Series(collection, mid)
                else Target.Season(collection)
        }
        if (path.firstOrNull() == "space") return Target.Uploader(path.getOrNull(1)?.number() ?: invalid())
        val page = url.queryParameter("p")?.let { it.toIntOrNull()?.takeIf { n -> n > 0 } ?: invalid() } ?: 1
        if (intl && path.dropLast(1).lastOrNull() == "video" && path.last().all(Char::isDigit)) {
            return Target.Video(avToBv(path.last().number()), page)
        }
        return video("${url.encodedPath}?${url.query}#${url.fragment}", page) ?: invalid()
    }

    private fun video(text: String, page: Int): Target.Video? {
        val match = id.find(text)?.value ?: return null
        val value = match.drop(2)
        val bv = if (match.startsWith("av", true)) avToBv(value.number()) else "BV$value"
        return Target.Video(bv, page)
    }

    // 与 apps/mobile 的 av2bv 保持相同的 51 位边界和字符交换顺序。
    private fun avToBv(aid: Long): String {
        val max = 1L shl 51
        if (aid >= max) invalid()
        val alphabet = "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf"
        var n = (aid or max) xor 23442827791579L
        val bv = "BV1000000000".toCharArray()
        for (i in 11 downTo 3) {
            bv[i] = alphabet[(n % 58).toInt()]
            n /= 58
        }
        bv[3] = bv[9].also { bv[9] = bv[3] }
        bv[4] = bv[7].also { bv[7] = bv[4] }
        return bv.concatToString()
    }
}
