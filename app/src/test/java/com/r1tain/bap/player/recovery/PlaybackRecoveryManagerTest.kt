package com.r1tain.bap.player.recovery

import org.junit.Assert.*
import org.junit.Test

class PlaybackRecoveryManagerTest {
    private var clock = 0L
    private val manager = PlaybackRecoveryManager { clock }
    private val a = "https://upos-a.example/v"
    private val b = "https://upos-b.example/v"

    @Test fun rotatesDistinctCandidatesBeforeRefreshing() {
        assertEquals(Decision.Open(a), manager.sources(listOf(a, a, b)))
        assertEquals(Decision.Open(b), manager.failure(Fault.CONNECT, 1234))
        assertEquals(Decision.Refresh, manager.failure(Fault.INTERRUPTED, 168606))
        assertEquals(168606L, manager.position)
    }

    @Test fun expiredUrlPrefersAlternateHostAfterRefresh() {
        manager.sources(listOf(a, b))
        assertEquals(Decision.Refresh, manager.failure(Fault.EXPIRED, 168606))
        assertEquals(Decision.Open(b), manager.sources(listOf(a, "$a?new", b)))
        assertEquals(168606L, manager.position)
    }

    @Test fun singleHostMayRefreshSignatureButCannotLoop() {
        manager.sources(listOf(a))
        assertEquals(Decision.Refresh, manager.failure(Fault.EXPIRED, 5))
        assertEquals(Decision.Open("$a?new"), manager.sources(listOf(a, "$a?new")))
        assertEquals(Decision.Refresh, manager.failure(Fault.EXPIRED, 5))
        assertEquals(Decision.Stop, manager.sources(listOf("$a?newer")))
        clock += 30_001
        manager.reset()
        assertEquals(Decision.Open(a), manager.sources(listOf(a)))
    }

    @Test fun totalRetriesAreBoundedAcrossMirrors() {
        manager.sources((1..10).map { "https://upos-$it.example/v" })
        repeat(6) { assertTrue(manager.failure(Fault.CONNECT, 0) is Decision.Open) }
        assertEquals(Decision.Stop, manager.failure(Fault.INTERRUPTED, 0))
    }

    @Test fun fatalStopsAndPositionIsKept() {
        manager.sources(listOf(a, b))
        assertEquals(Decision.Stop, manager.failure(Fault.FATAL, 9876))
        assertEquals(9876L, manager.position)
    }

    @Test fun startupTimeOnlyBreaksTiesWithinTierAndNetwork() {
        manager.sources(listOf(a))
        manager.ready(950)
        manager.reset()
        manager.sources(listOf(b))
        manager.ready(300)
        manager.reset()
        assertEquals(Decision.Open(b), manager.sources(listOf(a, b)))
        manager.networkChanged()
        assertEquals(Decision.Open(a), manager.sources(listOf(a, b)))
    }
}
