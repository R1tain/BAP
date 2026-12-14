package com.r1tain.bap

import com.r1tain.bap.api.BiliApi
import com.r1tain.bap.api.client.bapHttpClient
import com.r1tain.bap.api.model.*
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

class LiveApiTest {
    private val http = bapHttpClient()
    private val api = BiliApi(http, ::println)
    @Before fun enable() = assumeTrue(System.getenv("BAP_LIVE") == "1")

    private fun <T> ApiResult<T>.value(): T = when (this) {
        is ApiResult.Success -> value
        is ApiResult.Failure -> error(message)
    }

    @Test fun anonymousSearch() = runBlocking {
        val results = api.browse("音乐").value() as Listing.Results
        assertTrue(results.videos.isNotEmpty())
        println("videos=${results.videos.size}")
    }

    @Test fun video() = runBlocking {
        val parts = api.browse("av883362563").value() as Listing.Parts
        assertEquals(196018899L, parts.tracks.first().cid)
    }

    @Test fun audioBytes() = runBlocking {
        val sample = Track(Video("BV1fK4y1t7hj", "", "", ""), 196018899, 1, "", 0)
        val stream = api.audio(sample).value().selected
        println("quality=${stream.quality} candidates=${stream.urls.size}")
        val valid = stream.urls.any { url ->
            val req = Request.Builder().url(url).header("Range", "bytes=0-4095").build()
            try {
                http.newCall(req).execute().use { response ->
                    println("${req.url.host} HTTP ${response.code}")
                    response.isSuccessful && response.peekBody(4096).bytes().let {
                        it.size == 4096 && String(it, 4, 4, Charsets.US_ASCII) == "ftyp"
                    }
                }
            } catch (e: java.io.IOException) {
                println(e.javaClass.simpleName)
                false
            }
        }
        assertTrue("未读到 MP4 文件头", valid)
    }

    @Test fun publicListFromBothShareFormats() = runBlocking {
        val bv = "BV1jD1xzPEBr"
        for (url in listOf("https://www.bilibili.com/video/$bv/?share_source=copy_web", "https://bili2233.cn/fa2ioJG")) {
            val parts = api.open("【冯止水案】 $url", 1, null).value() as Listing.Parts
            val track = parts.tracks[parts.selected]
            assertEquals(bv, track.video.bvid)
            assertEquals(43966270933L, track.cid)
            val collection = requireNotNull(api.related(track.video).value())
            val index = collection.videos.indexOfFirst { it.bvid == bv }
            assertEquals(9094324L, collection.info.id)
            assertTrue(index >= 0)
            println("${collection.info.title} #${index + 1}/${collection.videos.size} cid=${track.cid}")
        }
    }

    @Test fun multiPageSeasonAndSeries() = runBlocking {
        val lists = api.directory(546195, 1).value()
        for (id in listOf(1903592L, 4684427L)) {
            val info = lists.lists.first { it.id == id }
            val result = api.collection(info).value().list
            assertEquals(info.count, result.videos.size)
            println("${info.kind} ${info.title} ${info.count}")
        }
    }
}
