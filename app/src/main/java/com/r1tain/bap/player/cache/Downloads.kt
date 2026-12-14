package com.r1tain.bap.player.cache

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.r1tain.bap.api.BiliApi
import com.r1tain.bap.api.resolver.AudioDecoders
import com.r1tain.bap.api.resolver.audioMime
import com.r1tain.bap.data.progress.CheckpointCodec
import com.r1tain.bap.player.model.Checkpoint
import com.r1tain.bap.player.model.Queue
import com.r1tain.bap.api.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

internal data class Download(val bytes: Long, val total: Long = 0, val running: Boolean = false,
    val complete: Boolean = false, val message: String = "", val extension: String = "m4a",
    val track: Track? = null)

internal fun downloadKey(track: Track, quality: Int) = "${track.video.bvid}-${track.cid}-$quality"

internal fun audioExtension(header: ByteArray, mime: String?, flacSupported: Boolean): String? {
    if (header.size < 8) return null
    val mp4 = String(header, 4, 4, Charsets.US_ASCII) == "ftyp"
    val flac = String(header, 0, 4, Charsets.US_ASCII) == "fLaC"
    return when {
        mp4 && mime == "audio/mp4a-latm" -> "m4a"
        mime == "audio/flac" && flacSupported && flac -> "flac"
        mime == "audio/flac" && flacSupported && mp4 -> "m4a"
        else -> null
    }
}

internal fun rangeLength(status: Int, range: String?, length: Long, offset: Long): Long {
    if (status == 200 && length > 0) return length
    if (status != 206) throw IOException("HTTP $status")
    val match = Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(range.orEmpty()) ?: throw IOException("Range")
    val (start, end, size) = match.destructured
    val total = size.toLong()
    if (start.toLong() != offset || end.toLong() != total - 1 || total <= offset ||
        length >= 0 && length != total - offset) throw IOException("Range")
    return total
}

internal class Downloads(
    private val context: Context,
    private val scope: CoroutineScope,
    private val api: BiliApi,
    private val http: OkHttpClient,
    private val log: (String) -> Unit,
) {
    private val dir by lazy { File(context.filesDir, "offline") }
    private val permits = kotlinx.coroutines.sync.Semaphore(2)
    private val jobs = mutableMapOf<String, Job>()
    private val states = MutableStateFlow<Map<String, Download>>(emptyMap())
    val status = states.asStateFlow()
    private fun file(key: String, extension: String = states.value[key]?.extension ?: "m4a") =
        File(dir, "$key.$extension")
    private fun metadata(key: String) = File(dir, "$key.json")
    private fun partial(key: String) = File(dir, "$key.part")

    private val index = scope.launch(Dispatchers.IO) {
        dir.mkdirs()
        for (file in dir.listFiles().orEmpty()) {
            val key = file.nameWithoutExtension
            if (file.extension !in setOf("m4a", "flac", "part") ||
                !key.matches(Regex("BV[a-zA-Z0-9]{10}-[0-9]+-[0-9]+"))) continue
            val quality = key.substringAfterLast('-').toIntOrNull() ?: continue
            if (key.substringAfter('-').substringBefore('-').toLongOrNull() == null) continue
            val mime = audioMime("", quality)
            if (mime != null && !AudioDecoders.supports(mime)) continue
            val track = try {
                metadata(key).takeIf { it.exists() }?.let { CheckpointCodec.decode(it.readText()).queue.current }
            } catch (e: Exception) {
                log("download metadata ${e.javaClass.simpleName}")
                null
            }
            val complete = file.extension != "part"
            if (complete && file.length() == 0L) {
                if (!file.delete()) log("empty download $key")
                continue
            }
            val entry = Download(file.length(), complete = complete, track = track,
                extension = if (complete) file.extension else "m4a")
            states.update { if (it[key]?.complete == true) it else it + (key to entry) }
        }
    }

    suspend fun awaitIndex() = index.join()

    private fun update(key: String, value: Download) = states.update {
        it + (key to value.copy(track = value.track ?: it[key]?.track))
    }

    fun trackFor(key: String): Track {
        val bv = key.substringBefore('-')
        val cid = key.substringAfter('-').substringBefore('-').toLong()
        return states.value[key]?.track ?: Track(Video(bv, bv, "", ""), cid, 1, "", 0)
    }

    suspend fun local(key: String): File? = withContext(Dispatchers.IO) {
        val entry = states.value[key]?.takeIf { it.complete } ?: return@withContext null
        val source = file(key)
        if (source.length() != entry.bytes || entry.bytes <= 0) {
            states.update { it - key }
            log("missing or truncated download $key")
            return@withContext null
        }
        source
    }

    fun pause(key: String) {
        jobs[key]?.cancel()
        log("download pause $key")
    }

    fun remove(key: String) {
        val old = jobs[key]
        old?.cancel()
        jobs[key] = scope.launch(Dispatchers.IO) {
            index.join()
            old?.join()
            if (listOf(file(key), partial(key), metadata(key)).any { it.exists() && !it.delete() }) {
                update(key, Download(file(key).length(), message = "删除失败"))
            } else states.update { it - key }
        }
    }

    fun startAll(tracks: List<Track>, quality: Int = 30280) {
        tracks.distinctBy { it.id }.forEach { start(it, quality) }
    }

    fun start(track: Track, quality: Int) {
        val key = downloadKey(track, quality)
        if (jobs[key]?.isCompleted == false || states.value[key]?.complete == true) return
        jobs.entries.removeAll { it.value.isCompleted }
        jobs[key] = scope.launch(Dispatchers.IO) {
            index.join()
            if (states.value[key]?.complete == true) return@launch
            val temp = partial(key)
            update(key, Download(temp.length(), running = true, track = track))
            try {
                metadata(key).writeText(CheckpointCodec.encode(Checkpoint(Queue(listOf(track), 0), 0, 1f, quality)))
                permits.withPermit {
                    fetch(track, quality, key, temp)
                }
            } catch (e: CancellationException) {
                update(key, Download(temp.length(), message = "已暂停"))
                throw e
            } catch (e: Exception) {
                log("download $key ${e.javaClass.simpleName}")
                update(key, Download(temp.length(), message = "下载异常，请重试"))
            }
        }
    }

    private suspend fun fetch(track: Track, quality: Int, key: String, temp: File) {
        val audio = api.audio(track, quality)
        if (audio !is ApiResult.Success || audio.value.selected.quality != quality || quality == 0) {
            update(key, Download(temp.length(), message = "当前音质无法下载独立音轨"))
            return
        }
        for (url in audio.value.selected.urls) {
            currentCoroutineContext().ensureActive()
            try {
                transfer(key, temp, url)
                currentCoroutineContext().ensureActive()
                val extension = validAudio(temp, track.durationMs)
                if (extension == null) {
                    if (!temp.delete()) throw IOException("invalid file")
                    throw IOException("invalid audio")
                }
                currentCoroutineContext().ensureActive()
                val destination = file(key, extension)
                if (!temp.renameTo(destination)) throw IOException("rename")
                update(key, Download(destination.length(), complete = true, extension = extension))
                log("download complete $key ${file(key).length()}")
                return
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                log("download $key ${e.javaClass.simpleName}")
                if (dir.usableSpace < 8L * 1024 * 1024) break
            }
        }
        update(key, Download(temp.length(), message = "下载失败，请检查网络和剩余空间"))
    }

    private suspend fun transfer(key: String, temp: File, url: String) {
        val offset = temp.length()
        val request = Request.Builder().url(url).header("Range", "bytes=$offset-")
            .header("Accept-Encoding", "identity").build()
        val call = http.newCall(request)
        coroutineScope {
            val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                call.execute().use { response -> writeResponse(response, key, temp, offset) }
            } finally {
                cancellation.cancel()
            }
        }
    }

    private suspend fun writeResponse(response: okhttp3.Response, key: String, temp: File, offset: Long) {
        if (response.code == 416 && offset > 0) {
            if (!temp.delete()) throw IOException("partial file")
            throw IOException("invalid offset")
        }
        val body = response.body ?: throw IOException("no body")
        val total = rangeLength(response.code, response.header("Content-Range"), body.contentLength(), offset)
        var written = if (response.code == 206) offset else 0L
        log("download $key HTTP ${response.code} offset=$written total=$total")
        if (dir.usableSpace < total - written + 8L * 1024 * 1024) throw IOException("disk space")
        val buffer = ByteArray(64 * 1024)
        var last = 0L
        java.io.FileOutputStream(temp, written > 0).use { out ->
            val input = body.byteStream()
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count == -1) break
                out.write(buffer, 0, count)
                written += count
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - last > 350) {
                    update(key, Download(written, total, running = true))
                    last = now
                }
            }
        }
        if (temp.length() != total) throw IOException("incomplete")
    }

    fun export(key: String, uri: Uri) {
        scope.launch(Dispatchers.IO) {
            index.join()
            val source = file(key)
            val state = states.value[key] ?: return@launch
            try {
                if (!state.complete || validAudio(source, state.track?.durationMs ?: 0) != state.extension) throw IOException("invalid audio")
                val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("output")
                output.use { sink -> source.inputStream().use { if (it.copyTo(sink) != state.bytes) throw IOException("size") } }
                if (source.exists()) update(key, state.copy(message = "导出成功"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("export ${e.javaClass.simpleName}")
                if (source.exists()) update(key, state.copy(message = "导出失败，请检查文件和可用空间"))
            }
        }
    }

    // 仅接受完整单音轨 MP4 或原生 FLAC，逐个检查样本能否读出以及时间戳是否递增。
    private suspend fun validAudio(file: File, expectedMs: Long): String? {
        val extractor = MediaExtractor()
        return try {
            val header = ByteArray(8)
            if (file.inputStream().use { it.read(header) } != 8) return null
            extractor.setDataSource(file.path)
            if (extractor.trackCount != 1) return null
            val format = extractor.getTrackFormat(0)
            val mime = format.getString(MediaFormat.KEY_MIME)
            val extension = audioExtension(header, mime,
                mime == "audio/flac" && AudioDecoders.supports(mime, format)) ?: return null
            extractor.selectTrack(0)
            val sample = ByteBuffer.allocate(256 * 1024)
            var lastUs = -1L
            do {
                currentCoroutineContext().ensureActive()
                val timestamp = extractor.sampleTime
                if (timestamp < 0 || timestamp < lastUs || extractor.readSampleData(sample, 0) <= 0) return null
                lastUs = timestamp
            } while (extractor.advance())
            extension.takeIf { lastUs > 0 && lastUs / 1000 >= expectedMs - 3000 }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("audio validation ${e.javaClass.simpleName}")
            null
        } finally {
            extractor.release()
        }
    }
}
