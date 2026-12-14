package com.r1tain.bap.player.engine

import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl

internal fun bufferTargetUs(weakNetwork: Boolean, bitrate: Long): Long {
    val seconds = if (weakNetwork) 45L else 24L
    val budget = if (bitrate > 0) (8_000_000L * 8 / bitrate).coerceAtLeast(8) else seconds
    return minOf(seconds, budget) * 1_000_000L
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class AudioBuffer : DefaultLoadControl() {
    @Volatile var weakNetwork = true
    @Volatile var bitrate = 0L
    private var loading = false

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val maxUs = bufferTargetUs(weakNetwork, bitrate)
        if (parameters.bufferedDurationUs < maxUs / 2) loading = true
        if (parameters.bufferedDurationUs >= maxUs) loading = false
        return loading && super.shouldContinueLoading(parameters)
    }
}
