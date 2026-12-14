package com.r1tain.bap.api.client

import com.r1tain.bap.api.model.ApiException
import com.r1tain.bap.api.model.Problem
import kotlinx.coroutines.*
import okhttp3.*
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal object Ipv4First : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        Dns.SYSTEM.lookup(hostname).sortedBy { it !is Inet4Address }
}

fun bapHttpClient() = OkHttpClient.Builder()
    .dns(Ipv4First)
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(10, TimeUnit.SECONDS)
    .addInterceptor { chain ->
        val request = chain.request().newBuilder()
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/157.0.0.0 Safari/537.36")
            .header("Referer", "https://www.bilibili.com/")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .build()
        chain.proceed(request)
    }.build()

internal data class Reply(val text: String, val location: String?, val headers: Headers)

// 仅合并 URL 和访客批次均相同的请求。最后一个订阅者退出时取消底层 Call，包括正在读取的响应体。
internal class Transport(client: OkHttpClient) {
    private val http = client.newBuilder().followRedirects(false).callTimeout(20, TimeUnit.SECONDS).build()
    private class Pending(val task: Deferred<Reply>, var users: Int = 0)
    private val pending = mutableMapOf<Pair<HttpUrl, GuestCookies.Batch?>, Pending>()

    suspend fun homeNut(): String? {
        val request = Request.Builder().url("https://www.bilibili.com/").head().build()
        return Cookie.parseAll(request.url, fetch(request).headers).firstOrNull { it.name == "b_nut" }?.value
    }

    suspend fun get(url: HttpUrl, guest: GuestCookies.Batch? = null): Reply {
        val key = url to guest
        val flight = synchronized(pending) {
            pending.getOrPut(key) {
                val request = Request.Builder().url(url).apply {
                    if (url.isHttps && url.host == "api.bilibili.com" && url.port == 443) {
                        guest?.header?.let { header("Cookie", it) }
                    }
                }.build()
                Pending(CoroutineScope(Dispatchers.IO).async(start = CoroutineStart.LAZY) { fetch(request) })
            }.also { it.users++ }
        }
        return try {
            flight.task.await()
        } finally {
            synchronized(pending) {
                if (--flight.users == 0) {
                    pending.remove(key)
                    flight.task.cancel()
                }
            }
        }
    }

    private suspend fun fetch(request: Request): Reply = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching {
                    response.use {
                        when {
                            it.isRedirect -> Reply("", it.header("Location"), it.headers)
                            it.isSuccessful -> Reply(it.body?.string().orEmpty(), null, it.headers)
                            else -> throw ApiException(Problem.HTTP, it.code)
                        }
                    }
                })
            }
        })
    }
}
