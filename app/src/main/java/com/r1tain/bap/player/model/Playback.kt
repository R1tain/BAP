package com.r1tain.bap.player.model

import com.r1tain.bap.api.model.Track
import kotlin.random.Random

enum class Mode(val label: String) { ORDER("顺序"), SHUFFLE("随机"), ONE("单曲") }
enum class Phase(val label: String) {
    IDLE("待播放"), RESOLVING("正在解析"), BUFFERING("缓冲中"), PLAYING("播放中"),
    PAUSED("已暂停"), RECOVERING("恢复中"), ERROR("播放失败")
}

data class Queue(val tracks: List<Track>, val index: Int, val mode: Mode = Mode.ORDER) {
    init { require(index in tracks.indices) }
    val current get() = tracks[index]

    fun move(from: Int, to: Int): Queue {
        if (from !in tracks.indices || to !in tracks.indices) return this
        val items = tracks.toMutableList()
        items.add(to, items.removeAt(from))
        val selected = when {
            index == from -> to
            index in (from + 1)..to -> index - 1
            index in to until from -> index + 1
            else -> index
        }
        return copy(tracks = items, index = selected)
    }

    fun remove(at: Int): Queue? {
        if (at !in tracks.indices) return this
        if (tracks.size == 1) return null
        val items = tracks.toMutableList().apply { removeAt(at) }
        return copy(tracks = items, index = if (at < index) index - 1 else index.coerceAtMost(items.lastIndex))
    }

    fun step(delta: Int, automatic: Boolean = false): Int? = when {
        automatic && mode == Mode.ONE -> index
        mode == Mode.SHUFFLE && tracks.size > 1 -> (index + Random.nextInt(1, tracks.size)) % tracks.size
        else -> (index + delta).takeIf { it in tracks.indices }
    }
}

internal fun Queue?.enqueueAll(tracks: List<Track>): Queue? = when {
    tracks.isEmpty() -> this
    this == null -> Queue(tracks, 0)
    else -> copy(tracks = this.tracks + tracks)
}

data class Checkpoint(val queue: Queue, val position: Long, val speed: Float, val quality: Int)
data class Playback(
    val queue: Queue? = null,
    val phase: Phase = Phase.IDLE,
    val speed: Float = 1f,
    val quality: Int? = null,
    val available: List<Int> = emptyList(),
    val message: String = "",
    val wantsPlay: Boolean = false,
    val storageError: String = "",
) {
    internal fun clearQueue(clearSession: () -> Unit): Playback {
        clearSession()
        return Playback(speed = speed)
    }
}
