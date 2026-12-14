package com.r1tain.bap.api

import com.r1tain.bap.api.client.BiliClient
import com.r1tain.bap.api.client.Transport
import com.r1tain.bap.api.model.*
import com.r1tain.bap.api.resolver.Links
import com.r1tain.bap.api.resolver.Streams
import com.r1tain.bap.api.search.Catalog
import com.r1tain.bap.api.search.PublicLists
import com.r1tain.bap.api.resolver.Target
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.IOException
import java.io.InterruptedIOException

class BiliApi(http: OkHttpClient, private val log: (String) -> Unit) {
    private val client = BiliClient(Transport(http), log)
    private val links = Links(client.transport)
    private val catalog = Catalog(client)
    private val lists = PublicLists(client, catalog)
    private val streams = Streams(client)

    suspend fun browse(query: String, page: Int = 1) = request { catalog.browse(links.resolve(query), page) }
    suspend fun open(query: String, page: Int, hint: Video?) = request {
        when (val target = links.resolve(query)) {
            is Target.Season -> Listing.Collection(lists.full(PublicList(target.id, 0, "视频合集", false, 0)))
            is Target.Series -> Listing.Collection(lists.full(PublicList(target.id, target.mid, "视频系列", true, 0)))
            is Target.Video -> catalog.parts(target, hint)
            else -> catalog.browse(target, page)
        }
    }
    suspend fun metadata(video: Video) = request { lists.metadata(video) }
    suspend fun related(video: Video) = request { lists.related(lists.metadata(video)) }
    suspend fun directory(mid: Long, page: Int) = request { lists.directory(mid, page) }
    suspend fun collection(info: PublicList) = request { Listing.Collection(lists.full(info)) }
    suspend fun tracks(videos: List<Video>, progress: suspend (Int) -> Unit) = request {
        videos.flatMapIndexed { index, video ->
            currentCoroutineContext().ensureActive()
            val pages = client.pages(video.bvid)
            val parts = catalog.tracks(video, pages)
            progress(index + 1)
            parts
        }
    }

    suspend fun audio(track: Track, quality: Int = 30280) = request { streams.resolve(track, quality) }

    private suspend fun <T> request(block: suspend () -> T): ApiResult<T> = withContext(Dispatchers.IO) {
        try {
            ApiResult.Success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val error = when (e) {
                is ApiException -> ApiResult.Failure(e.problem, e.code)
                is InterruptedIOException -> ApiResult.Failure(Problem.TIMEOUT)
                is IOException -> ApiResult.Failure(Problem.NETWORK)
                else -> ApiResult.Failure(Problem.FORMAT)
            }
            log("${error.message} ${e.javaClass.simpleName}")
            error
        }
    }
}
