package com.r1tain.bap.player.service

import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Binder
import android.os.IBinder
import android.widget.Toast
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.r1tain.bap.MainActivity
import com.r1tain.bap.api.BiliApi
import com.r1tain.bap.api.client.bapHttpClient
import com.r1tain.bap.api.model.*
import com.r1tain.bap.core.PlaybackLog
import com.r1tain.bap.data.playlist.PlaylistBackup
import com.r1tain.bap.player.model.Queue
import com.r1tain.bap.player.engine.PlaybackEngine
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit

internal fun searchTerm(input: String) = input.trim().takeIf { it.isNotEmpty() }

data class CatalogState(
    val query: String = "",
    val page: Int = 1,
    val items: Listing? = null,
    val message: String = "",
    val related: VideoList? = null,
    val canGoBack: Boolean = false,
    val loading: Boolean = false,
    val adding: List<Track>? = null,
)

class PlaybackService : MediaSessionService() {
    inner class LocalBinder : Binder() {
        val service get() = this@PlaybackService
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val http = bapHttpClient().newBuilder().readTimeout(5, TimeUnit.SECONDS).build()
    private val api = BiliApi(http, ::log)
    internal val covers = com.r1tain.bap.api.client.Covers(http, ::log)
    private lateinit var session: MediaSession
    internal lateinit var engine: PlaybackEngine
        private set
    private val results = MutableStateFlow(CatalogState())
    val catalog = results.asStateFlow()
    private var search: Job? = null

    private val journal by lazy { PlaybackLog({ filesDir }, scope) }
    private fun log(event: String) = journal.record(event)

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun document(failure: String, action: suspend () -> String) {
        scope.launch {
            val message = try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("document ${e.javaClass.simpleName}")
                failure
            }
            toast(message)
        }
    }

    fun exportLog(uri: Uri) = document("日志导出失败，请检查存储空间") {
        journal.export { contentResolver.openOutputStream(uri, "wt") }
        "日志已导出"
    }

    fun backupPlaylists(uri: Uri) = document("歌单导出失败，请检查存储空间") {
        val json = engine.exportPlaylists()
        withContext(Dispatchers.IO) {
            checkNotNull(contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(json) }
        }
        "歌单已导出"
    }

    fun restorePlaylists(uri: Uri) = document("歌单恢复失败，请检查文件和存储空间") {
        val lists = withContext(Dispatchers.IO) {
            val text = checkNotNull(contentResolver.openInputStream(uri)).bufferedReader().use { it.readText() }
            try {
                PlaylistBackup.decode(text)
            } catch (_: IllegalArgumentException) {
                null
            }
        } ?: return@document "歌单备份文件格式无效"
        val stats = engine.restorePlaylists(lists)
        "导入 ${stats.imported} 个歌单，新增 ${stats.added} 首曲目"
    }

    private val history = ArrayDeque<CatalogState>()

    val searchHistory get() = engine.searchHistory

    fun removeSearchHistory(term: String) = engine.updateSearchHistory { removeSearchHistory(term) }

    fun clearSearchHistory() = engine.updateSearchHistory { clearSearchHistory() }

    fun clearSearch() {
        search?.cancel()
        history.clear()
        results.value = CatalogState()
    }

    fun back() {
        search?.cancel()
        history.removeLastOrNull()?.let { results.value = it }
    }

    private fun load(query: String, page: Int = 1, push: Boolean = false,
                     fetch: suspend () -> ApiResult<Listing>) {
        search?.cancel()
        if (push) {
            if (history.size >= 8) history.removeFirst()
            history.addLast(results.value.copy(message = "", loading = false))
        }
        val initial = CatalogState(query, page, message = "查询中…", canGoBack = history.isNotEmpty())
        results.value = initial
        search = scope.launch {
            when (val result = fetch()) {
                is ApiResult.Failure -> results.value = initial.copy(message = result.message)
                is ApiResult.Success -> {
                    val listing = result.value
                    val current = initial.copy(items = listing, message = "")
                    results.value = current
                    if (listing is Listing.Parts) {
                        val parent = history.lastOrNull()
                        val known = (parent?.items as? Listing.Collection)?.list ?: parent?.related
                        if (known != null && known.videos.any { it.bvid == listing.tracks.first().video.bvid }) {
                            results.value = current.copy(related = known)
                            return@launch
                        }
                        val video = listing.tracks.first().video
                        results.value = current.copy(message = "正在查找所属合集和系列…")
                        val detail = when (val result = api.metadata(video)) {
                            is ApiResult.Success -> result.value
                            is ApiResult.Failure -> {
                                results.value = current.copy(message = "合集查询失败，${result.message}")
                                return@launch
                            }
                        }
                        val parts = listing.copy(tracks = listing.tracks.map { it.copy(video = detail) })
                        val enriched = current.copy(items = parts)
                        if (detail.mid <= 0 && detail.seasonId <= 0) {
                            results.value = enriched
                            return@launch
                        }
                        results.value = enriched.copy(message = "正在查找所属合集和系列…")
                        results.value = when (val related = api.related(detail)) {
                            is ApiResult.Success -> enriched.copy(related = related.value)
                            is ApiResult.Failure -> enriched.copy(message = "合集查询失败，${related.message}")
                        }
                    }
                }
            }
        }
    }

    fun browse(query: String, page: Int? = null, video: Video? = null) {
        val term = searchTerm(query) ?: return clearSearch()
        if (video == null) {
            history.clear()
            if (page == null) engine.updateSearchHistory { recordSearch(term) }
        }
        load(term, page ?: 1, push = video != null) { api.open(term, page ?: 1, video) }
    }

    fun directory(mid: Long, page: Int = 1, push: Boolean = true) {
        load("UP 主的合集和系列", page, push) { api.directory(mid, page) }
    }

    fun collection(info: PublicList) {
        load(info.title, push = true) { api.collection(info) }
    }

    fun cancelList() {
        search?.cancel()
        results.value = results.value.copy(loading = false, message = "")
    }

    fun enqueueAll(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        engine.enqueueAll(tracks)
        toast("已加入队列，共 ${tracks.size} 首")
    }

    fun dismissAddDialog() {
        results.value = results.value.copy(adding = null)
    }

    fun addList(list: VideoList) = readList(list) { tracks ->
        results.value = results.value.copy(adding = tracks)
    }

    fun enqueueList(list: VideoList) = readList(list, ::enqueueAll)

    fun playList(list: VideoList, startAt: Int) = readList(list) { tracks ->
        val index = tracks.indexOfFirst { it.video.bvid == list.videos[startAt].bvid }
        if (index < 0) {
            results.value = results.value.copy(message = "无法找到所选视频")
        } else {
            engine.select(Queue(tracks, index))
            results.value = results.value.copy(message = "已开始播放，共 ${tracks.size} 首")
        }
    }

    private fun readList(list: VideoList, complete: (List<Track>) -> Unit) {
        if (list.videos.isEmpty() || results.value.loading) return
        search?.cancel()
        val original = results.value.copy(loading = false, message = "")
        fun progress(loaded: Int) {
            results.value = original.copy(loading = true, message = "正在读取分 P $loaded / ${list.videos.size}")
        }
        progress(0)
        search = scope.launch {
            val result = api.tracks(list.videos) { loaded ->
                withContext(Dispatchers.Main) { progress(loaded) }
            }
            when (result) {
                is ApiResult.Failure -> results.value = original.copy(message = result.message)
                is ApiResult.Success -> {
                    results.value = original
                    complete(result.value)
                }
            }
        }
    }

    private fun evictConnections() {
        // TLS 关闭可能写入网络，服务销毁后也要能完成清理。
        val pool = http.connectionPool
        http.dispatcher.executorService.execute { pool.evictAll() }
    }

    private var active: Network? = null
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            scope.launch {
                val changed = active != network
                if (changed) {
                    evictConnections()
                    active = network
                    log("network $network")
                }
                val online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                val weak = !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                engine.network(online, weak, changed)
            }
        }

        override fun onLost(network: Network) {
            scope.launch {
                if (active == network) {
                    active = null
                    log("lost $network")
                    engine.network(false, true, true)
                }
            }
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(androidx.media3.session.DefaultMediaNotificationProvider(this).apply {
            setSmallIcon(com.r1tain.bap.R.drawable.bap_notification)
        })
        engine = PlaybackEngine(applicationContext, scope, api, http, ::log)
        val activity = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, engine.sessionPlayer).setSessionActivity(activity).build()
        addSession(session)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(callback)
    }

    override fun onBind(intent: Intent?): IBinder? {
        engine.timer.calibrate()
        val binder = super.onBind(intent)
        return if (intent?.action == LOCAL) LocalBinder() else binder
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(callback)
        scope.cancel()
        session.release()
        engine.release()
        evictConnections()
        super.onDestroy()
    }

    companion object {
        const val LOCAL = "com.r1tain.bap.LOCAL"
    }
}
