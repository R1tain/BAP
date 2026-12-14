package com.r1tain.bap.core

import android.util.Log
import kotlinx.coroutines.*
import java.io.File
import java.io.OutputStream
import java.time.Instant

internal class PlaybackLog(directory: () -> File, private val scope: CoroutineScope) {
    private val directory by lazy(directory)
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val recent get() = File(directory, "playback.log")
    private val previous get() = File(directory, "playback.old")

    fun record(event: String) {
        val text = event.replace(Regex("https?://\\S+"), "[链接]").take(512)
        Log.i("BAP", text)
        scope.launch(io) {
            try {
                val line = "${Instant.now()} $text\n".toByteArray()
                if (recent.length() + line.size > 1024 * 1024 && !recent.renameTo(previous)) {
                    Log.w("BAP", "log rotation failed")
                    return@launch
                }
                recent.appendBytes(line)
            } catch (e: Exception) {
                Log.w("BAP", "log write ${e.javaClass.simpleName}")
            }
        }
    }

    suspend fun export(destination: () -> OutputStream?) = withContext(io) {
        requireNotNull(destination()).use { output ->
            for (file in listOf(previous, recent)) {
                if (file.exists()) file.inputStream().use { it.copyTo(output) }
            }
        }
    }
}
