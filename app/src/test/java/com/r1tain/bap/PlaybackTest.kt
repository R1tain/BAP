package com.r1tain.bap

import com.r1tain.bap.api.model.Track
import com.r1tain.bap.api.model.Video
import com.r1tain.bap.data.progress.CheckpointCodec
import com.r1tain.bap.player.model.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlaybackTest {
    private val video = Video("BV1fK4y1t7hj", "标题", "https://i.example/cover", "作者")
    private val tracks = List(3) { Track(video, 196018899L + it, it + 1, "分 P $it", 14_400_000) }

    @Test fun enqueueAllPreservesDuplicatesPositionAndMode() {
        val empty: Queue? = null
        assertNull(empty.enqueueAll(emptyList()))
        assertEquals(Queue(tracks, 0), empty.enqueueAll(tracks))
        val queue = Queue(tracks, 1, Mode.ONE)
        assertSame(queue, queue.enqueueAll(emptyList()))
        assertEquals(Queue(tracks + tracks.reversed(), 1, Mode.ONE), queue.enqueueAll(tracks.reversed()))
    }

    @Test fun clearingQueueStopsPlaybackAndForgetsSessionButKeepsSpeed() {
        val queue = Queue(tracks, 1, Mode.SHUFFLE)
        var session: Checkpoint? = Checkpoint(queue, 5000, 1.25f, 30280)
        val playing = Playback(queue, Phase.PLAYING, 1.25f, 30280, wantsPlay = true)
        val cleared = playing.clearQueue { session = null }
        assertNull(session)
        assertNull(cleared.queue)
        assertEquals(Playback(speed = 1.25f), cleared)
        assertNull(Queue(tracks.take(1), 0).remove(0))
    }

    @Test fun queueModesAndBoundaries() {
        val order = Queue(tracks, 0)
        assertNull(order.step(-1))
        assertEquals(1, order.step(1))
        assertNull(order.copy(index = 2).step(1, automatic = true))
        val single = order.copy(mode = Mode.ONE)
        assertEquals(0, single.step(1, automatic = true))
        assertEquals(1, single.step(1))
        val shuffle = order.copy(mode = Mode.SHUFFLE)
        repeat(25) { assertTrue(shuffle.step(1) in 1..2) }
    }

    @Test fun restoreLongAudioAndQueueWithoutStreamUrl() {
        val checkpoint = Checkpoint(Queue(tracks, 1, Mode.ONE), 13_123_456, 1.25f, 30232)
        val encoded = CheckpointCodec.encode(checkpoint)
        assertEquals(checkpoint, CheckpointCodec.decode(encoded))
        val fields = JSONObject(encoded).getJSONArray("tracks").getJSONObject(0).keys().asSequence().toSet()
        assertEquals(setOf("bv", "title", "cover", "author", "cid", "page", "part", "duration"), fields)
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidQueueIndexRejected() {
        val encoded = CheckpointCodec.encode(Checkpoint(Queue(tracks, 0), 1000, 1f, 30280))
        CheckpointCodec.decode(JSONObject(encoded).put("index", 3).toString())
    }
}
