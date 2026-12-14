package com.r1tain.bap

import com.r1tain.bap.api.client.*
import com.r1tain.bap.api.model.*
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class GuestCookiesTest {
    private val batches = AtomicInteger()
    private val targets = AtomicInteger()

    private fun client(status: Int = 200, code: Int = 0, always: Boolean = false): BiliClient {
        val http = OkHttpClient.Builder().addInterceptor {
            val request = it.request()
            val reply = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            val cookie = request.header("Cookie")
            val body = when (request.url.host) {
                "www.bilibili.com" -> {
                    assertNull(cookie)
                    reply.addHeader("Set-Cookie", "b_nut=123; Path=/; Secure")
                    reply.addHeader("Set-Cookie", "ignored=private; Path=/")
                    ""
                }
                "api.bilibili.com" -> if (request.url.encodedPath.endsWith("/spi")) {
                    assertNull(cookie)
                    val number = batches.incrementAndGet()
                    """{"code":0,"data":{"b_3":"third$number","b_4":"fourth$number"}}"""
                } else {
                    val n = batches.get()
                    assertEquals("buvid3=third$n; buvid4=fourth$n; b_nut=123", cookie)
                    if (targets.incrementAndGet() == 1 || always) {
                        reply.code(status)
                        """{"code":$code,"data":{}}"""
                    } else """{"code":0,"data":{}}"""
                }
                else -> {
                    assertNull(cookie)
                    ""
                }
            }
            reply.body(body.toResponseBody()).build()
        }.build()
        return BiliClient(Transport(http)) {}
    }

    @Test fun sharedBootstrapAndNoThirdPartyCookies() = runBlocking {
        val client = client()
        coroutineScope { repeat(4) { launch { client.get("/test/$it") } } }
        client.transport.get("https://b23.tv/a".toHttpUrl(), GuestCookies.Batch("buvid3=test"))
        assertEquals(1, batches.get())
        assertEquals(4, targets.get())
    }

    @Test fun guestRefreshOn412ThenReuse() = runBlocking {
        val client = client(status = 412)
        client.get("/test")
        client.get("/test")
        assertEquals(2, batches.get())
        assertEquals(3, targets.get())
    }

    @Test fun unsigned352RefreshesOnlyOnce() = runBlocking {
        val client = client(code = -352, always = true)
        try {
            client.get("/test")
            fail("expected failure")
        } catch (e: ApiException) {
            assertEquals(-352, e.code)
        }
        assertEquals(2, batches.get())
        assertEquals(2, targets.get())
    }

    @Test fun persistent412StopsAfterSecondAttempt() = runBlocking {
        val client = client(status = 412, always = true)
        try {
            client.get("/test")
            fail("expected failure")
        } catch (e: ApiException) {
            assertEquals(412, e.code)
        }
        assertEquals(2, batches.get())
        assertEquals(2, targets.get())
    }
}
