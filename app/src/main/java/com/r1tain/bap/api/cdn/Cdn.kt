package com.r1tain.bap.api.cdn

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object Cdn {
    private val ipResource = Regex("""/v\d+/resource(?:/.*)?""")

    fun rank(url: HttpUrl): Int {
        val host = url.host
        val os = url.queryParameter("os")?.lowercase()
        return when {
            os == "pcdn" || "pcdn" in host || host.endsWith(".szbdyd.com") -> 4
            os == "mcdn" || "mcdn.bilivideo." in host -> 3
            os == "bcache" || "-bcache-" in host -> 2
            url.port !in listOf(80, 443) ||
                host.all { it.isDigit() || it == '.' } && ipResource.matches(url.encodedPath) -> 4
            host.startsWith("upos-") -> 0
            else -> 1
        }
    }

    fun order(urls: List<String>) = urls.distinct().mapNotNull { original ->
        original.toHttpUrlOrNull()?.let { original to rank(it) }
    }.sortedBy { it.second }.map { it.first }
}
