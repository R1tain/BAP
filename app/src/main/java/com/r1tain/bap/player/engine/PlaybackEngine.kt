package com.r1tain.bap.player.engine

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.*
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.HttpDataSource
import com.r1tain.bap.player.cache.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import com.r1tain.bap.api.BiliApi
import com.r1tain.bap.api.model.*
import com.r1tain.bap.data.progress.ProgressStore
import com.r1tain.bap.data.playlist.*
import com.r1tain.bap.player.timer.SleepTimer
import com.r1tain.bap.player.timer.AndroidWakeAlarm
import com.r1tain.bap.player.model.*
import com.r1tain.bap.player.recovery.*
import com.r1tain.bap.player.session.SessionPlayer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.net.ConnectException
import java.net.UnknownHostException

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PlaybackEngine(
    context: Context,
    private val scope: CoroutineScope,
    private val api: BiliApi,
    http: OkHttpClient,
    private val log: (String) -> Unit,
) : Player.Listener {
    private val cacheScope = CoroutineScope(AudioCache.storage + SupervisorJob())
    private val cacheReady = cacheScope.async { AudioCache(context, http, log) }
    private lateinit var cache: AudioCache
    val downloads = Downloads(context, scope, api, http, log)
    private var cacheKey = ""
    private var localKey: String? = null
    private var invalidated = false
    private var cacheOnly = false
    private var reclaimed = false
    private val cacheBytes = MutableStateFlow(0L)
    val automaticBytes = cacheBytes.asStateFlow()

    fun refreshCache(clear: Boolean = false) {
        scope.launch {
            try {
                val cache = cacheReady.await()
                val active = cacheKey.takeIf { attached && localKey == null }
                cacheBytes.value = withContext(Dispatchers.IO) {
                    if (clear) cache.clearExcept(active)
                    cache.space()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("cache cleanup ${e.javaClass.simpleName}")
                snapshot = snapshot.copy(storageError = "自动缓存操作失败")
            }
        }
    }
    private val buffer = AudioBuffer()
    private val player = ExoPlayer.Builder(context)
        .setAudioAttributes(AudioAttributes.DEFAULT, true)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .setLoadControl(buffer)
        .setMediaSourceFactory(DefaultMediaSourceFactory(DataSource.Factory { cache.source.createDataSource() })
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(0)))
        .build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                .setAudioOffloadPreferences(AudioOffloadPreferences.Builder()
                    .setAudioOffloadMode(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED)
                    .setIsSpeedChangeSupportRequired(false).build())
                .build()
        }
    val sessionPlayer = SessionPlayer(player, ::skip, ::setPlaying)
    private val mutable = MutableStateFlow(Playback())
    val state = mutable.asStateFlow()
    private var snapshot: Playback
        get() = mutable.value
        set(value) {
            if (value.phase != mutable.value.phase) log("${value.queue?.current?.id} ${value.phase}")
            mutable.value = value
        }
    private val recovery = PlaybackRecoveryManager(SystemClock::elapsedRealtime)
    val timer = SleepTimer(scope, AndroidWakeAlarm(context), { snapshot.wantsPlay || player.isPlaying }) {
        setPlaying(false)
    }
    private val libraryState = MutableStateFlow(Library())
    val library = libraryState.asStateFlow()
    private val searches = MutableStateFlow<List<String>>(emptyList())
    val searchHistory = searches.asStateFlow()
    private val db = ProgressStore(context)
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val writes = CoroutineScope(io + SupervisorJob())
    private var request: Job? = null
    private var periodic: Job? = null
    private var pendingPosition = 0L
    private var requestedQuality = 30280
    private var attached = false
    private var waitingForNetwork = false
    private var connected = context.getSystemService(android.net.ConnectivityManager::class.java).activeNetwork != null
    private var openedAt = 0L
    private var ready = false

    init {
        player.addListener(this)
        refreshLibrary()
        updateSearchHistory { loadSearchHistory() }
        replaceRequest {
            val saved = read { db.load() } ?: return@replaceRequest
            snapshot = Playback(queue = saved.queue, speed = saved.speed)
            requestedQuality = saved.quality
            speed(saved.speed)
            updateCommands()
            start(saved.position)
        }
    }

    fun updateSearchHistory(change: com.r1tain.bap.data.progress.SearchHistoryStore.() -> List<String>) {
        write("搜索历史读写失败") { searches.value = db.searches.change() }
    }

    private fun refreshLibrary(change: () -> Unit = {}) {
        scope.launch {
            read {
                change()
                LibraryTables.read(db.readableDatabase)
            }?.let { libraryState.value = it }
        }
    }

    fun playlist(name: String, change: (List<Track>) -> List<Track>?) {
        refreshLibrary {
            val current = LibraryTables.read(db.readableDatabase).lists[name].orEmpty()
            LibraryTables.replace(db.writableDatabase, name, change(current))
        }
    }

    fun addToPlaylist(name: String, tracks: List<Track>) {
        playlist(name) { it.appendUnique(tracks) }
    }

    suspend fun exportPlaylists() = withContext(io) {
        PlaylistBackup.encode(LibraryTables.read(db.readableDatabase).lists)
    }

    suspend fun restorePlaylists(lists: Playlists): PlaylistBackup.Merge {
        val (library, stats) = withContext(io) { LibraryTables.restore(db.writableDatabase, lists) }
        libraryState.value = library
        return stats
    }

    fun enqueueAll(tracks: List<Track>) {
        val current = snapshot.queue
        val updated = current.enqueueAll(tracks) ?: return
        if (updated === current) return
        if (current == null) {
            select(updated, play = true)
            savePendingQueue(updated)
        } else edit(updated)
    }

    // 解析中也保存队列，沿用数据库断点，避免用尚未加载的位置覆盖进度。
    private fun savePendingQueue(queue: Queue) {
        val speed = snapshot.speed
        val quality = snapshot.quality ?: requestedQuality
        write { db.save(Checkpoint(queue, db.position(queue.current.id), speed, quality)) }
    }

    fun enqueue(track: Track) {
        val queue = snapshot.queue
        if (queue == null) select(Queue(listOf(track), 0), play = false)
        else edit(queue.copy(tracks = queue.tracks + track))
    }

    fun edit(queue: Queue) {
        snapshot = snapshot.copy(queue = queue)
        updateCommands()
        if (attached && ready) save() else savePendingQueue(queue)
    }

    fun remove(at: Int) {
        val queue = snapshot.queue ?: return
        val updated = queue.remove(at)
        when {
            updated == null -> clearQueue()
            at == queue.index -> select(updated, play = snapshot.wantsPlay)
            else -> edit(updated)
        }
    }

    fun clearQueue() {
        save()
        request?.cancel()
        detach()
        pendingPosition = 0L
        snapshot = snapshot.clearQueue { write { db.clearSession() } }
        sessionPlayer.queueChanged(false, false)
    }

    private fun replaceRequest(block: suspend () -> Unit) {
        request?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) { block() }
        request = job
        job.start()
    }

    private suspend fun <T> read(block: () -> T): T? = try {
        withContext(io) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("storage read ${e.javaClass.simpleName}")
        snapshot = snapshot.copy(storageError = "读取进度失败")
        null
    }

    fun position(): Long = if (attached) player.currentPosition.coerceAtLeast(0) else pendingPosition
    fun duration(): Long = player.duration.takeIf { attached && it > 0 }
        ?: snapshot.queue?.current?.durationMs ?: 0

    private fun save(position: Long = position()) {
        val queue = snapshot.queue ?: return
        if (!attached || !ready) return
        val savedPosition = if (player.playbackState == Player.STATE_ENDED) 0 else position
        val checkpoint = Checkpoint(queue, savedPosition, snapshot.speed, snapshot.quality ?: requestedQuality)
        write { db.save(checkpoint) }
    }

    private fun write(error: String = "保存进度失败，请检查存储空间", block: () -> Unit) {
        writes.launch {
            try {
                block()
            } catch (e: Exception) {
                log("storage write ${e.javaClass.simpleName}")
                scope.launch { snapshot = snapshot.copy(storageError = error) }
            }
        }
    }

    fun select(queue: Queue, fromStart: Boolean = false, play: Boolean = true) {
        save()
        detach()
        snapshot = Playback(queue, Phase.RESOLVING, snapshot.speed, wantsPlay = play)
        updateCommands()
        pendingPosition = 0
        replaceRequest {
            val position = if (fromStart) 0L else read { db.position(queue.current.id) } ?: 0L
            start(position)
        }
    }

    fun playDownload(track: Track, quality: Int) {
        requestedQuality = quality
        select(Queue(listOf(track), 0))
    }

    fun skip(delta: Int) {
        val queue = snapshot.queue ?: return
        queue.step(delta)?.let { select(queue.copy(index = it)) }
    }

    fun mode(mode: Mode) {
        val queue = snapshot.queue ?: return
        snapshot = snapshot.copy(queue = queue.copy(mode = mode))
        updateCommands()
        save()
    }

    private fun updateCommands() {
        val queue = snapshot.queue ?: return
        sessionPlayer.queueChanged(queue.step(-1) != null, queue.step(1) != null)
    }

    fun speed(value: Float) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setAudioOffloadPreferences(AudioOffloadPreferences.Builder()
                .setAudioOffloadMode(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED)
                .setIsSpeedChangeSupportRequired(value != 1f).build()).build()
        player.setPlaybackSpeed(value)
        snapshot = snapshot.copy(speed = player.playbackParameters.speed)
        save()
    }

    fun quality(value: Int) {
        if (value == snapshot.quality || value !in snapshot.available) return
        requestedQuality = value
        val pos = position()
        save()
        detach()
        replaceRequest { start(pos) }
    }

    fun seek(position: Long) {
        if (!attached) return
        player.seekTo(position.coerceAtLeast(0))
        if (!snapshot.wantsPlay) save()
    }

    fun setPlaying(play: Boolean) {
        if (play && timer.calibrate()) return
        if (snapshot.queue == null) return
        snapshot = snapshot.copy(wantsPlay = play)
        if (play && snapshot.phase == Phase.ERROR) {
            replaceRequest { start(pendingPosition) }
        } else if (attached) {
            if (play && player.playbackState == Player.STATE_ENDED) player.seekTo(0)
            player.playWhenReady = play
        }
    }

    private fun detach() {
        attached = false
        ready = false
        waitingForNetwork = false
        periodic?.cancel()
        player.stop()
        player.clearMediaItems()
    }

    private suspend fun start(position: Long) {
        waitingForNetwork = false
        invalidated = false
        reclaimed = false
        localKey = null
        recovery.reset()
        pendingPosition = position
        resolve()
    }

    private suspend fun resolve() {
        val track = snapshot.queue?.current ?: return
        snapshot = snapshot.copy(phase = Phase.RESOLVING, message = "", storageError = "", quality = null)
        cacheOnly = false
        localKey = null
        cache = try {
            cacheReady.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("cache open ${e.javaClass.simpleName}")
            fail("无法打开音频缓存，请检查存储空间")
            return
        }
        downloads.awaitIndex()
        val cached = downloads.status.value.filter { (name, state) ->
            state.complete && name.startsWith("${track.video.bvid}-${track.cid}-")
        }.keys.mapNotNull { it.substringAfterLast('-').toIntOrNull() }
        val preferred = if (!connected && requestedQuality !in cached)
            cached.maxOrNull() ?: requestedQuality else requestedQuality
        val key = downloadKey(track, preferred)
        val local = if (invalidated) null else downloads.local(key)
        if (local != null) {
            localKey = key
            snapshot = snapshot.copy(quality = preferred, message = "离线播放",
                available = (snapshot.available + cached + preferred).distinct())
            log("local $key at $pendingPosition")
            open(track, android.net.Uri.fromFile(local).toString())
            return
        }
        val full = if (invalidated) null else withContext(Dispatchers.IO) {
            try {
                cache.completeKey(track, requestedQuality)
            } catch (e: RuntimeException) {
                if (e is CancellationException) throw e
                log("cache index ${e.javaClass.simpleName}")
                null
            }
        }
        if (full != null) {
            cacheKey = full
            cacheOnly = true
            snapshot = snapshot.copy(quality = requestedQuality, message = "自动缓存播放",
                available = (snapshot.available + cached + requestedQuality).distinct())
            log("cache complete $cacheKey at $pendingPosition")
            open(track, "bap-cache:///audio")
            return
        }
        when (val result = api.audio(track, requestedQuality)) {
            is ApiResult.Failure -> {
                if (!connected && result.problem in listOf(Problem.NETWORK, Problem.TIMEOUT)) {
                    waitForNetwork()
                } else {
                    fail(result.message)
                }
            }
            is ApiResult.Success -> {
                val audio = result.value
                buffer.bitrate = audio.selected.bitrate
                val actual = audio.selected.quality
                cacheKey = audioKey(track, audio.selected)
                snapshot = snapshot.copy(available = audio.available, quality = actual,
                    message = if (actual == requestedQuality) "" else "目标音质不可用，已切换至 $actual")
                apply(recovery.sources(audio.selected.urls))
            }
        }
    }

    private fun waitForNetwork() {
        waitingForNetwork = true
        snapshot = snapshot.copy(phase = Phase.RECOVERING, message = "等待网络恢复")
    }

    private suspend fun apply(decision: Decision) {
        val track = snapshot.queue?.current ?: return
        when (decision) {
            Decision.Stop -> fail("所有音频地址均不可用，请重试")
            Decision.Refresh -> resolve()
            is Decision.Open -> {
                log("open ${track.id} P${track.page} ${decision.url.toHttpUrl().host} at $pendingPosition")
                open(track, decision.url)
            }
        }
    }

    private fun open(track: Track, url: String) {
        val item = MediaItem.Builder().setMediaId(track.id).setUri(url)
            .setCustomCacheKey(if (localKey == null) cacheKey else null)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title)
                .setArtist(track.video.author).build()).build()
        snapshot = snapshot.copy(phase = Phase.BUFFERING)
        openedAt = SystemClock.elapsedRealtime()
        if (cacheOnly) {
            val source = androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(cache.offline)
                .createMediaSource(item)
            player.setMediaSource(source, pendingPosition)
        } else player.setMediaItem(item, pendingPosition)
        attached = true
        player.playWhenReady = snapshot.wantsPlay
        player.prepare()
    }

    private fun fail(message: String) {
        snapshot = snapshot.copy(phase = Phase.ERROR, message = message, wantsPlay = false)
    }

    override fun onPlayerError(error: PlaybackException) {
        val causes = generateSequence<Throwable>(error) { it.cause }.toList()
        val http = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
        val fault = when {
            http in listOf(403, 404, 410) -> Fault.EXPIRED
            causes.any { it is UnknownHostException || it is ConnectException } -> Fault.CONNECT
            error.errorCode in 2000..2008 -> Fault.INTERRUPTED
            else -> Fault.FATAL
        }
        log("error ${error.errorCodeName} $fault http=$http")
        if (!attached) return
        if (ready) pendingPosition = position()
        save()
        detach()
        snapshot = snapshot.copy(phase = Phase.RECOVERING)
        if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED) {
            if (!snapshot.wantsPlay || reclaimed) {
                fail("系统已回收解码器，点播放可重新加载")
            } else {
                reclaimed = true
                replaceRequest { yield(); resolve() }
            }
            return
        }
        val malformed = error.errorCode in 3000..3004
        val missing = error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
        if (!invalidated && (malformed || missing || cacheOnly && fault == Fault.INTERRUPTED)) {
            invalidated = true
            val badFile = localKey
            localKey = null
            replaceRequest {
                yield()
                if (badFile != null) downloads.remove(badFile)
                else withContext(Dispatchers.IO) { cache.clear(cacheKey) }
                resolve()
            }
            return
        }
        if (!connected && fault != Fault.FATAL) {
            waitForNetwork()
            return
        }
        val decision = recovery.failure(fault, pendingPosition)
        pendingPosition = recovery.position
        replaceRequest {
            yield()
            if (snapshot.phase == Phase.RECOVERING && !waitingForNetwork) apply(decision)
        }
    }

    fun network(online: Boolean, weak: Boolean, changed: Boolean) {
        val reconnected = online && !connected
        connected = online
        buffer.weakNetwork = weak
        if (!online) return
        if (changed || reconnected) recovery.networkChanged()
        if (waitingForNetwork) {
            waitingForNetwork = false
            replaceRequest { resolve() }
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        periodic?.cancel()
        if (isPlaying) {
            val track = snapshot.queue?.current
            if (track != null && library.value.history.firstOrNull()?.id != track.id) {
                refreshLibrary { LibraryTables.record(db.writableDatabase, track) }
            }
            periodic = scope.launch {
                var intervals = 0
                while (isActive) {
                    delay(30_000)
                    timer.calibrate()
                    if (++intervals == 2) recovery.stablePlayback()
                    save()
                }
            }
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!attached) return
        snapshot = snapshot.copy(wantsPlay = playWhenReady)
        if (!playWhenReady) save()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (!attached || player.playerError != null) return
        val phase = when (player.playbackState) {
            Player.STATE_ENDED -> {
                if (!events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) return
                val queue = snapshot.queue ?: return
                val next = if (timer.finishTrack()) null else queue.step(1, automatic = true)
                if (next != null) {
                    select(queue.copy(index = next), fromStart = true)
                } else {
                    if (snapshot.phase != Phase.PAUSED || snapshot.wantsPlay) {
                        snapshot = snapshot.copy(phase = Phase.PAUSED, wantsPlay = false)
                        player.pause()
                        save(0L)
                    }
                }
                return
            }
            Player.STATE_BUFFERING -> Phase.BUFFERING
            Player.STATE_READY -> if (player.isPlaying) Phase.PLAYING else Phase.PAUSED
            else -> return
        }
        snapshot = snapshot.copy(phase = phase)
        if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && player.playbackState == Player.STATE_READY) {
            if (!ready) {
                val elapsed = SystemClock.elapsedRealtime() - openedAt
                recovery.ready(elapsed)
                log("ready in ${elapsed}ms quality=${snapshot.quality}")
                ready = true
                save()
            }
        }
    }

    fun release() {
        timer.schedule(null)
        save()
        request?.cancel()
        player.removeListener(this)
        player.release()
        writes.launch { db.close() }
        cacheScope.launch {
            try {
                cacheReady.await().release()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("cache close ${e.javaClass.simpleName}")
            } finally {
                cacheScope.cancel()
            }
        }
    }
}
