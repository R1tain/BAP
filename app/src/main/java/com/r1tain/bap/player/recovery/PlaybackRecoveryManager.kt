package com.r1tain.bap.player.recovery

import com.r1tain.bap.api.cdn.Cdn
import okhttp3.HttpUrl.Companion.toHttpUrl

internal enum class Fault { CONNECT, INTERRUPTED, EXPIRED, FATAL }
internal sealed interface Decision {
    data class Open(val url: String) : Decision
    data object Refresh : Decision
    data object Stop : Decision
}

// 每次连续故障独立计数，刷新 playurl 不能重置预算。
internal class PlaybackRecoveryManager(private val now: () -> Long) {
    private var attempts = 0
    private var refreshes = 0
    private var candidates = emptyList<String>()
    private val tried = mutableSetOf<String>()
    private val cooldown = mutableMapOf<String, Long>()
    private val failures = mutableMapOf<String, Int>()
    private val startupMs = mutableMapOf<String, Long>()
    private var current: String? = null
    var position = 0L
        private set

    fun reset() {
        position = 0L
        attempts = 0
        refreshes = 0
        candidates = emptyList()
        tried.clear()
        current = null
    }

    fun stablePlayback() {
        attempts = 0
        refreshes = 0
        tried.clear()
        current?.let(tried::add)
    }

    fun networkChanged() {
        startupMs.clear()
        cooldown.clear()
        failures.clear()
        tried.clear()
    }

    // 只记录实际播放的首次就绪耗时，不额外探测候选地址。
    fun ready(elapsedMs: Long) {
        val host = current?.toHttpUrl()?.host ?: return
        if (startupMs.size >= 64) startupMs.remove(startupMs.keys.first())
        startupMs[host] = elapsedMs
        failures.remove(host)
        cooldown.remove(host)
    }

    fun sources(urls: List<String>): Decision {
        candidates = Cdn.order(urls)
        val time = now()
        cooldown.entries.removeAll { (host, until) ->
            if (until <= time) failures.remove(host)
            until <= time
        }
        return next()
    }

    fun failure(fault: Fault, positionMs: Long): Decision {
        position = positionMs.coerceAtLeast(0)
        if (fault == Fault.FATAL || ++attempts > 6) return Decision.Stop
        current?.toHttpUrl()?.host?.let { host ->
            if (timeExpired(host)) failures.remove(host)
            cooldown[host] = now() + 30_000
            failures[host] = (failures[host] ?: 0) + 1
        }
        if (fault == Fault.EXPIRED) return refresh()
        return next()
    }

    private fun timeExpired(host: String) = now() >= (cooldown[host] ?: 0)

    private fun next(): Decision {
        val time = now()
        val url = candidates.filterNot { it in tried }
            .filter { (failures[it.toHttpUrl().host] ?: 0) < 2 || time >= (cooldown[it.toHttpUrl().host] ?: 0) }
            .minWithOrNull(compareBy<String>(
                { (cooldown[it.toHttpUrl().host] ?: 0) > time },
                { Cdn.rank(it.toHttpUrl()) },
                { startupMs[it.toHttpUrl().host] ?: Long.MAX_VALUE },
            ))
            ?: return refresh()
        current = url
        tried.add(url)
        return Decision.Open(url)
    }

    private fun refresh(): Decision =
        if (++refreshes <= 2) Decision.Refresh else Decision.Stop
}
