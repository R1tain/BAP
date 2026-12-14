package com.r1tain.bap

import com.r1tain.bap.api.BiliApi
import com.r1tain.bap.api.client.Transport
import com.r1tain.bap.api.model.*
import com.r1tain.bap.api.resolver.Links
import com.r1tain.bap.api.resolver.Target
import com.r1tain.bap.api.wbi.Wbi
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class ApiTest {
    private val img = "7cd084941338484aae1ad9425b84077c.png"
    private val sub = "4932caff0ff746eab6f01bf08b70ac45.png"
    private val nav = """{"code":-101,"data":{"wbi_img":{"img_url":"https://i/$img","sub_url":"https://i/$sub"}}}"""
    private val bv = "BV1fK4y1t7hj"

    private fun http(reply: (HttpUrl) -> String) = OkHttpClient.Builder().addInterceptor {
        val body = if (it.request().url.encodedPath == "/x/frontend/finger/spi")
            """{"code":0,"data":{"b_3":"three","b_4":"four","b_nut":"123"}}"""
        else reply(it.request().url)
        Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK").body(body.toResponseBody()).build()
    }.build()

    @Test fun wbiEncodesOnce() {
        val query = Wbi(img, sub).query(mapOf("z" to "2", "a" to "曲 !'()*+~"), 123)
        assertEquals("a=%E6%9B%B2%20%2B~&wts=123&z=2&w_rid=1f03baa3505f26da0213d16f43b44ea8", query)
    }

    @Test fun links() = runBlocking {
        val links = Links(Transport(http { """<link rel="canonical" href="https://www.bilibili.com/video/$bv?p=2">""" }))
        for (input in listOf("av883362563", "bv1fK4y1t7hj", "bilibili.tv/en/video/883362563")) {
            assertEquals(Target.Video(bv, 1), links.resolve(input))
        }
        for (host in listOf("b23.tv", "bili2233.cn", "bili.im")) {
            assertEquals(Target.Video(bv, 2), links.resolve("分享 https://$host/abc。"))
        }
        assertEquals(Target.Uploader(123), links.resolve("space.bilibili.com/123"))
        assertEquals(Target.Series(45, 123), links.resolve("space.bilibili.com/123/lists/45?type=series"))
        assertEquals(Target.Season(45), links.resolve("space.bilibili.com/123/lists/45"))
    }

    @Test fun invalidInputs() = runBlocking {
        val api = BiliApi(http { error("Unexpected request") }, {})
        for (raw in listOf("av0", "av2251799813685248", "https://b23.tv.example.org/abc", "", "bilibili.com/video/$bv?p=0")) {
            assertEquals(ApiResult.Failure(Problem.INPUT), api.browse(raw))
        }
    }

    @Test fun refreshAndFilter() = runBlocking {
        val requests = mutableListOf<HttpUrl>()
        val api = BiliApi(http { url ->
            requests += url
            when (requests.size) {
                1, 3 -> nav
                2 -> """{"code":-403}"""
                else -> """{"code":0,"data":{"numPages":3,"result":[{"type":"ketang"},{"bvid":"$bv","title":"<em>曲</em>","pic":"//i/p"}]}}"""
            }
        }, {})
        val result = api.browse("曲 +!", 2)
        assertEquals(ApiResult.Success(Listing.Results(listOf(Video(bv, "曲", "https://i/p", "")), true)), result)
        assertEquals(2, requests.count { it.encodedPath.endsWith("/nav") })
        assertEquals("曲 +", requests.last().queryParameter("keyword"))
        assertEquals("2", requests.last().queryParameter("page"))
    }

    @Test fun verificationIsNotAnEmptySearchOrParseFailure() = runBlocking {
        val api = BiliApi(http {
            if (it.encodedPath.endsWith("/nav")) nav else """{"code":0,"data":{"v_voucher":"challenge"}}"""
        }, {})
        assertEquals(ApiResult.Failure(Problem.VERIFICATION), api.browse("音乐"))
    }

    @Test fun rejectedTwiceStops() = runBlocking {
        var count = 0
        val api = BiliApi(http {
            count++
            if (it.encodedPath.endsWith("/nav")) nav else """{"code":-352}"""
        }, {})
        assertEquals(ApiResult.Failure(Problem.SIGNATURE, -352), api.browse("音乐"))
        assertEquals(4, count)
    }

    @Test fun selectPartAndMirrors() = runBlocking {
        val primary = "https://edge.example/v?os=mcdn"
        val mirror = "https://upos-a.example/v?token=abc%2B"
        val api = BiliApi(http {
            when {
                it.encodedPath.endsWith("/nav") -> nav
                it.encodedPath.endsWith("/view") ->
                    """{"code":0,"data":{"bvid":"$bv","title":"A","pages":[{"cid":42,"page":1},{"cid":43,"page":2}]}}"""
                else -> """{"code":0,"data":{"dash":{"audio":[
                     {"id":30216,"baseUrl":"https://other/v"},
                     {"id":30232,"base_url":"$primary","backup_url":["$mirror","$primary","bad","https://x/v?os=bcache","https://x/v?os=pcdn"]}
                ]}}}"""
            }
        }, {})
        val parts = (api.browse("bilibili.com/video/$bv?p=2") as ApiResult.Success).value as Listing.Parts
        val track = parts.tracks[parts.selected]
        assertEquals(43L, track.cid)
        val audio = (api.audio(track) as ApiResult.Success).value
        assertEquals(30232, audio.selected.quality)
        assertEquals(listOf(mirror, "https://x/v?os=bcache", primary, "https://x/v?os=pcdn"), audio.selected.urls)
    }

    @Test fun browsePublicListsAndUploaderOnSecondPage() = runBlocking {
        val item = """{"bvid":"$bv","title":"音乐","upper":{"name":"UP"}}"""
        val requests = mutableListOf<HttpUrl>()
        val api = BiliApi(http { url ->
            requests += url
            when (url.encodedPath) {
                "/x/web-interface/nav" -> nav
                "/x/space/wbi/arc/search" -> """{"code":0,"data":{"list":{"vlist":[$item]},"page":{"count":61}}}"""
                "/x/series/archives" -> """{"code":0,"data":{"archives":[$item],"page":{"total":41}}}"""
                "/x/space/fav/season/list" -> """{"code":0,"data":{"medias":[$item],"info":{"media_count":41}}}"""
                else -> """{"code":0,"data":{"medias":[$item],"has_more":true}}"""
            }
        }, {})
        for (path in listOf("123", "123/lists/45?type=series", "123/lists/45", "123/favlist?fid=45")) {
            val result = api.browse("https://space.bilibili.com/$path", 2)
            assertEquals(ApiResult.Success(Listing.Results(listOf(Video(bv, "音乐", "", "UP")), true)), result)
            assertEquals("2", requests.last().queryParameter("pn"))
        }
        assertEquals(listOf("30", "20", "20", "40"), requests.drop(1).map { it.queryParameter("ps") })
    }
    @Test fun seasonMergesPagesInOrderAndDeduplicates() = runBlocking {
        val first = """{"bvid":"$bv","title":"A"}"""
        val next = """{"bvid":"BV1jD1xzPEBr","title":"B"}"""
        val api = BiliApi(http { url ->
            val items = if (url.queryParameter("pn") == "1") first else "$first,$next"
            """{"code":0,"data":{"medias":[$items],"info":{"title":"全部","media_count":21}}}"""
        }, {})
        val result = api.open("space.bilibili.com/123/lists/45", 1, null) as ApiResult.Success
        val list = (result.value as Listing.Collection).list
        assertEquals(listOf(bv, "BV1jD1xzPEBr"), list.videos.map { it.bvid })
        assertEquals("全部", list.info.title)
    }

    @Test fun titleMatchWithoutVideoIsRejected() = runBlocking {
        val api = BiliApi(http { url ->
            when (url.encodedPath) {
                "/x/web-interface/nav" -> nav
                "/x/polymer/web-space/seasons_series_list" ->
                    """{"code":0,"data":{"items_lists":{"page":{"total":1},"seasons_list":[{"meta":{"title":"《少年包青天》系列","season_id":123,"total":1}}]}}}"""
                else -> """{"code":0,"data":{"medias":[{"bvid":"BV1jD1xzPEBr","title":"B"}],"info":{"media_count":1}}}"""
            }
        }, {})
        assertNull((api.related(Video(bv, "《少年包青天2》", "", "", 123)) as ApiResult.Success).value)
    }

    @Test fun repeatedPageDoesNotLoop() = runBlocking {
        var calls = 0
        val api = BiliApi(http {
            calls++
            """{"code":0,"data":{"archives":[{"bvid":"$bv","title":"A"}],"page":{"total":1000}}}"""
        }, {})
        assertEquals(ApiResult.Failure(Problem.FORMAT), api.open("space.bilibili.com/123/lists/45?type=series", 1, null))
        assertEquals(2, calls)
    }

    @Test fun allPartsKeepVideoOrder() = runBlocking {
        val videos = listOf(bv, "BV1jD1xzPEBr").map { Video(it, "A", "", "") }
        val api = BiliApi(http { url ->
            assertEquals("/x/player/pagelist", url.encodedPath)
            """{"code":0,"data":[{"cid":42,"page":1},{"cid":43,"page":2}]}"""
        }, {})
        val counts = mutableListOf<Int>()
        val tracks = (api.tracks(videos) { counts += it } as ApiResult.Success).value
        assertEquals(listOf(1,2), counts)
        assertEquals(listOf(1,2,1,2), tracks.map { it.page })
        assertEquals(videos, tracks.map { it.video }.distinct())
    }
}
