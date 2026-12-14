package com.r1tain.bap

import com.r1tain.bap.player.cache.*
import com.r1tain.bap.player.engine.bufferTargetUs
import com.r1tain.bap.api.model.*
import com.r1tain.bap.api.resolver.Streams
import com.r1tain.bap.api.client.*
import com.r1tain.bap.player.timer.WakeAlarm
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import com.r1tain.bap.player.timer.SleepTimer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class LocalFeaturesTest {
    @Test fun bufferBudgetIsBoundedAndAdaptsToNetwork() {
        assertEquals(45_000_000L, bufferTargetUs(true, 192000))
        assertEquals(24_000_000L, bufferTargetUs(false, 192000))
        assertEquals(24_000_000L, bufferTargetUs(false, 0))
        assertEquals(16_000_000L, bufferTargetUs(true, 4_000_000))
        assertEquals(8_000_000L, bufferTargetUs(false, 12_000_000))
    }

    @Test fun resumeChecksOffsetAndContentLength() {
        assertEquals(99L, rangeLength(206, "bytes 35-98/99", 64, 35))
        assertEquals(99L, rangeLength(200, null, 99, 35))
        assertEquals(99L, rangeLength(206, "bytes 0-98/99", -1, 0))
        assertThrows(IOException::class.java) { rangeLength(206, "bytes 0-98/99", 99, 35) }
        assertThrows(IOException::class.java) { rangeLength(206, "bytes 35-98/99", 32, 35) }
        assertThrows(IOException::class.java) { rangeLength(403, null, 99, 0) }
        assertThrows(IOException::class.java) { rangeLength(206, "bytes 35-65/99", 31, 35) }
    }

    private class Alarm : WakeAlarm {
        var end: Long? = null
        var fire: (() -> Unit)? = null
        override fun arm(deadline: Long, check: () -> Unit) {
            end = deadline
            fire = check
        }
        override fun cancel() {
            end = null
            fire = null
        }
    }

    @Test fun endOfTrackTimerIsConsumedOnce() = runBlocking {
        val timer = SleepTimer(this, Alarm(), { true }, { 0L }) { fail("Unexpected countdown") }
        timer.schedule(15)
        timer.schedule(0)
        assertTrue(timer.finishTrack())
        assertNull(timer.minutes.value)
        assertFalse(timer.finishTrack())
        timer.schedule(60)
        timer.schedule(null)
        assertFalse(timer.finishTrack())
    }
    @Test fun countdownSurvivesPauseAndSleepAndFiresOnce() = runBlocking {
        val alarm = Alarm()
        var time = 100L
        var playing = true
        var pauses = 0
        val timer = SleepTimer(this, alarm, { playing }, { time }) { pauses++ }
        timer.schedule(15)
        assertEquals(900100L, alarm.end)
        val callback = alarm.fire!!
        playing = false
        time += 14 * 60000
        timer.calibrate()
        assertEquals(1, timer.minutes.value)
        playing = true
        time += 65000
        callback()
        callback()
        assertNull(alarm.end)
        assertNull(timer.minutes.value)
        assertEquals(1, pauses)
    }

    @Test fun expiredWhilePausedAndStaleAlarmsDoNotPause() = runBlocking {
        val alarm = Alarm()
        var time = 0L
        val timer = SleepTimer(this, alarm, { false }, { time }) { fail("paused") }
        timer.schedule(1)
        val stale = alarm.fire!!
        timer.schedule(2)
        time += 60000
        stale()
        assertEquals(1, timer.minutes.value)
        time += 60000
        timer.calibrate()
        assertNull(timer.minutes.value)
        timer.schedule(1)
        timer.schedule(null)
        assertNull(alarm.fire)
        stale()
        assertNull(timer.minutes.value)
    }

    @Test fun cacheKeyAndRangeAreIndependentOfAddress() {
        val track = Track(Video("BV1jD1xzPEBr", "", "", ""), 43966270933, 1, "", 0)
        val stream = Stream(30280, 192000, listOf("https://a/a?token=old"), "MP4A.40.2")
        val key = audioKey(track, stream)
        assertEquals("BV1jD1xzPEBr:43966270933:30280:mp4a.40.2", key)
        assertEquals(key, audioKey(track, stream.copy(urls = listOf("https://b/b?token=new"))))
        assertNotEquals(key, audioKey(track, stream.copy(quality = 30232)))
        assertNotEquals(key, audioKey(track, stream.copy(codec = "flac")))
        val request = Request.Builder().url(stream.urls.first()).build()
        assertEquals(listOf("bytes=0-"), request.withAudioRange().headers("Range"))
        for (range in listOf("bytes=0-999", "bytes=500-", "bytes=400-799")) {
            val chunk = request.newBuilder().header("range", range).build()
            assertEquals(listOf(range), chunk.withAudioRange().headers("Range"))
        }
    }

    @Test fun onlyDecodablePremiumStreamsAreOffered() {
        val data = JSONObject("""{"dash":{
            "audio":[{"id":30280,"baseUrl":"https://audio/a"}],
            "dolby":{"audio":[{"id":30250,"codecs":"ec-3","baseUrl":"https://audio/b"}]},
            "flac":{"audio":{"id":30251,"codecs":"fLaC","baseUrl":"https://audio/c"}}
        }}""")
        val client = BiliClient(Transport(OkHttpClient()), {})
        val limited = Streams(client) { false }.choose(data, 30251)
        assertEquals(30280, limited.selected.quality)
        assertEquals(listOf(30280), limited.available)
        val lossless = Streams(client) { it == "audio/flac" }.choose(data, 30251)
        assertEquals(listOf(30280, 30251), lossless.available)
        assertEquals(30251, lossless.selected.quality)
        assertEquals(30250, Streams(client) { it == "audio/eac3" }.choose(data, 30250).selected.quality)
    }

    @Test fun extensionRequiresMatchingContainerAndDecoder() {
        val mp4 = "0000ftyp".toByteArray()
        val flac = "fLaC0000".toByteArray()
        assertEquals("m4a", audioExtension(mp4, "audio/mp4a-latm", false))
        assertEquals("m4a", audioExtension(mp4, "audio/flac", true))
        assertEquals("flac", audioExtension(flac, "audio/flac", true))
        assertNull(audioExtension(flac, "audio/flac", false))
        assertNull(audioExtension(flac, "audio/mp4a-latm", true))
        assertNull(audioExtension(mp4, "video/avc", true))
    }
}
