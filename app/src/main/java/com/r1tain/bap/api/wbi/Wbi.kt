package com.r1tain.bap.api.wbi

import com.r1tain.bap.api.model.ApiException
import com.r1tain.bap.api.model.Problem
import java.net.URLEncoder
import java.security.MessageDigest

// Orpheus WbiUtil 的前 32 个索引，参数过滤与 mobile 的 encWbi 一致。
internal class Wbi(imgUrl: String, subUrl: String) {
    private val mixin: String
    init {
        fun key(url: String) = url.substringBefore('?').substringAfterLast('/').substringBefore('.')
            .takeIf { it.length == 32 } ?: throw ApiException(Problem.SIGNATURE)
        val keys = key(imgUrl) + key(subUrl)
        val order = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
        )
        mixin = order.map { keys[it] }.joinToString("")
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
        .replace("+", "%20").replace("%7E", "~")

    fun query(params: Map<String, String>, seconds: Long = System.currentTimeMillis() / 1000): String {
        val sorted = (params + ("wts" to seconds.toString())).toSortedMap()
        val query = sorted.entries.joinToString("&") { (name, value) ->
            val clean = value.filterNot { it in "!'()*" }
            "${encode(name)}=${encode(clean)}"
        }
        val digest = MessageDigest.getInstance("MD5").digest((query + mixin).toByteArray())
        return query + "&w_rid=" + digest.joinToString("") { "%02x".format(it) }
    }
}
