package com.r1tain.bap.player.cache

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.cache.ContentMetadata
import com.r1tain.bap.api.resolver.AudioDecoders
import com.r1tain.bap.api.resolver.audioMime
import com.r1tain.bap.api.model.Stream
import com.r1tain.bap.api.model.Track
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

internal fun audioKey(track: Track, stream: Stream): String =
    "${track.id}:${stream.quality}:${stream.codec.trim().lowercase()}"

internal fun Request.withAudioRange(): Request =
    if (header("Range") != null) this else newBuilder().header("Range", "bytes=0-").build()

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class AudioCache(context: Context, http: OkHttpClient, private val log: (String) -> Unit) {
    // 同一进程内，旧服务释放与新服务打开缓存目录按顺序执行。
    companion object {
        val storage = Dispatchers.IO.limitedParallelism(1)
    }

    private val db = StandaloneDatabaseProvider(context)
    // Media3 构造完分片 Range 后再补全首段请求，保留所有非零偏移和有界范围。
    private val upstream = OkHttpDataSource.Factory(http.newBuilder()
        .addInterceptor { chain -> chain.proceed(chain.request().withAudioRange()) }.build())
    private val store = SimpleCache(File(context.cacheDir, "audio"),
        LeastRecentlyUsedCacheEvictor(1024L * 1024 * 1024), db)
    private val cached = CacheDataSource.Factory()
        .setCache(store)
        .setCacheKeyFactory { spec -> requireNotNull(spec.key) { "Missing audio key" } }
        .setUpstreamDataSourceFactory(upstream)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        .setEventListener(object : CacheDataSource.EventListener {
            override fun onCachedBytesRead(cacheSizeBytes: Long, cachedBytesRead: Long) {
                log("cache hit $cachedBytesRead bytes")
            }
            override fun onCacheIgnored(reason: Int) = log("cache ignored $reason")
        })
    val source: DataSource.Factory = DefaultDataSource.Factory(context, cached)
    val offline: DataSource.Factory = CacheDataSource.Factory().setCache(store)
        .setCacheKeyFactory { spec -> requireNotNull(spec.key) }
        .setUpstreamDataSourceFactory(null)

    fun completeKey(track: Track, quality: Int): String? =
        store.keys.firstOrNull { key ->
            if (!key.startsWith("${track.id}:$quality:")) return@firstOrNull false
            val mime = audioMime(key.substringAfterLast(':'), quality)
            if (mime != null && !AudioDecoders.supports(mime)) return@firstOrNull false
            val length = ContentMetadata.getContentLength(store.getContentMetadata(key))
            length > 0 && store.isCached(key, 0, length)
        }

    fun space() = store.cacheSpace
    fun clearExcept(active: String?) {
        store.keys.filterNot { it == active }.forEach(store::removeResource)
    }
    fun clear(key: String) = store.removeResource(key)
    fun release() {
        store.release()
        db.close()
    }
}
