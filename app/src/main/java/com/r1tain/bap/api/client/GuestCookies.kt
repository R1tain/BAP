package com.r1tain.bap.api.client

import com.r1tain.bap.api.model.ApiException
import com.r1tain.bap.api.model.Problem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

// 只保留服务端签发的匿名字段。对象身份区分刷新批次，不将 Cookie 写入日志或磁盘。
internal class GuestCookies(private val transport: Transport, private val log: (String) -> Unit) {
    class Batch(val header: String?)
    private val mutex = Mutex()
    private var cached: Batch? = null

    suspend fun current(rejected: Batch? = null): Batch = mutex.withLock {
        cached?.let { if (it !== rejected) return it }
        cached = null
        try {
            val url = "https://api.bilibili.com/x/frontend/finger/spi".toHttpUrl()
            val reply = transport.get(url)
            val json = JSONObject(reply.text)
            if (json.getInt("code") != 0) throw ApiException(Problem.REMOTE, json.getInt("code"))
            val data = json.getJSONObject("data")
            val cookies = Cookie.parseAll(url, reply.headers).associateBy { it.name }
            fun field(name: String, alias: String = name): String? =
                (cookies[name]?.value ?: data.optString(alias)).takeIf { value ->
                    value.isNotEmpty() && value != "null" && value.all { it in '!'..'~' && it !in ";,\"" }
                }
            val third = field("buvid3", "b_3") ?: throw ApiException(Problem.FORMAT)
            val fourth = field("buvid4", "b_4") ?: throw ApiException(Problem.FORMAT)
            val nut = field("b_nut") ?: try {
                transport.homeNut()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("guest header ${e.javaClass.simpleName}")
                null
            }
            Batch(buildString {
                append("buvid3=$third; buvid4=$fourth")
                if (!nut.isNullOrEmpty() && nut.all { it in '0'..'9' }) append("; b_nut=$nut")
            }).also { cached = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("guest bootstrap ${e.javaClass.simpleName}")
            Batch(null)
        }
    }
}
