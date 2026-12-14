package com.r1tain.bap

import com.r1tain.bap.api.client.Transport
import com.r1tain.bap.api.resolver.Links
import com.r1tain.bap.api.resolver.Target
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class TransportTest {
    @Test fun redirectRetainsPart() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor {
            Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1)
                .code(302).message("Found").body("".toResponseBody())
                .header("Location", "https://www.bilibili.com/video/BV1fK4y1t7hj?p=3").build()
        }.build()
        assertEquals(Target.Video("BV1fK4y1t7hj", 3), Links(Transport(http)).resolve("b23.tv/abc"))
    }

    @Test fun onlyLastCancellationStopsSharedRequest() = runBlocking {
        val calls = AtomicInteger()
        val started = CompletableDeferred<Call>()
        val release = CountDownLatch(1)
        val transport = Transport(OkHttpClient.Builder().addInterceptor {
            calls.incrementAndGet()
            started.complete(it.call())
            release.await(5, TimeUnit.SECONDS)
            Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("done".toResponseBody()).build()
        }.build())
        val url = "https://test.example/".toHttpUrl()
        try {
            val first = launch(start = CoroutineStart.UNDISPATCHED) { transport.get(url) }
            val second = launch(start = CoroutineStart.UNDISPATCHED) { transport.get(url) }
            val call = withTimeout(5000) { started.await() }
            first.cancelAndJoin()
            assertFalse(call.isCanceled())
            second.cancelAndJoin()
            assertTrue(call.isCanceled())
            assertEquals(1, calls.get())
        } finally {
            release.countDown()
        }
    }
}
