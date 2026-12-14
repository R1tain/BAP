package com.r1tain.bap.api.client

import com.r1tain.bap.api.model.ApiException
import com.r1tain.bap.api.model.Problem
import com.r1tain.bap.api.wbi.Wbi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.time.LocalDate

internal class BiliClient(val transport: Transport, private val log: (String) -> Unit) {
    private val guests = GuestCookies(transport, log)
    private val mutex = Mutex()
    private var cached: Pair<LocalDate, Wbi>? = null

    private suspend fun signer(rejected: Wbi? = null): Wbi = mutex.withLock {
        val today = LocalDate.now()
        cached?.let { if (it.first == today && it.second !== rejected) return it.second }
        cached = null
        log("WBI refresh")
        val nav = get("/x/web-interface/nav").optJSONObject("wbi_img")
            ?: throw ApiException(Problem.SIGNATURE)
        Wbi(nav.optString("img_url"), nav.optString("sub_url")).also { cached = today to it }
    }

    suspend fun get(path: String, params: Map<String, String> = emptyMap(), signed: Boolean = false) =
        response(path, params, signed).getJSONObject("data")

    suspend fun pages(bvid: String) = response("/x/player/pagelist", mapOf("bvid" to bvid), false)
        .getJSONArray("data")

    private suspend fun response(path: String, params: Map<String, String>, signed: Boolean): JSONObject {
        var key = if (signed) signer() else null
        var guest = guests.current()
        repeat(2) { attempt ->
            val builder = "https://api.bilibili.com$path".toHttpUrl().newBuilder()
            if (key != null) builder.encodedQuery(key.query(params))
            else params.forEach { (name, value) -> builder.addQueryParameter(name, value) }
            val json = try {
                JSONObject(transport.get(builder.build(), guest).text)
            } catch (e: ApiException) {
                if (attempt != 0 || e.problem != Problem.HTTP || e.code != 412) throw e
                log("guest refresh HTTP 412")
                guest = guests.current(guest)
                return@repeat
            }
            val code = json.getInt("code")
            if (json.optJSONObject("data")?.has("v_voucher") == true && code == 0) {
                throw ApiException(Problem.VERIFICATION)
            }
            if (code == 0 || path == "/x/web-interface/nav" && code == -101) {
                return json
            }
            if (attempt == 0 && code == -352) {
                log("guest refresh -352")
                guest = guests.current(guest)
                if (key != null) key = signer(key)
                return@repeat
            }
            if (key == null || code !in setOf(-403, -352)) throw ApiException(Problem.REMOTE, code)
            log("WBI rejected $code")
            if (attempt == 0) key = signer(key) else throw ApiException(Problem.SIGNATURE, code)
        }
        throw ApiException(Problem.SIGNATURE)
    }
}
