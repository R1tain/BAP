package com.r1tain.bap.api.model

data class Video(val bvid: String, val title: String, val cover: String, val author: String,
    val mid: Long = 0, val seasonId: Long = 0)

data class PublicList(val id: Long, val mid: Long, val title: String, val series: Boolean,
    val count: Int, val previews: List<String> = emptyList()) {
    val kind get() = if (series) "系列" else "合集"
}

data class VideoList(val info: PublicList, val videos: List<Video>)

data class Track(val video: Video, val cid: Long, val page: Int, val part: String, val durationMs: Long) {
    val id get() = "${video.bvid}:$cid"
    val title get() = if (part.isBlank() || part == video.title) video.title else "${video.title} · P$page $part"
}

sealed interface Listing {
    data class Results(val videos: List<Video>, val more: Boolean, val title: String = "") : Listing
    data class Directory(val mid: Long, val lists: List<PublicList>, val more: Boolean) : Listing
    data class Collection(val list: VideoList) : Listing
    data class Parts(val tracks: List<Track>, val selected: Int) : Listing
}

data class Stream(val quality: Int, val bitrate: Long, val urls: List<String>, val codec: String = "")
data class Audio(val selected: Stream, val available: List<Int>)

enum class Problem(val label: String) {
    INPUT("无法识别链接或分 P"), NETWORK("网络连接失败"), TIMEOUT("请求超时"),
    HTTP("服务器请求失败"), REMOTE("B 站接口拒绝请求"), SIGNATURE("签名密钥失效"),
    VERIFICATION("B 站要求验证，请稍后重试或直接粘贴视频链接"),
    FORMAT("返回数据不完整"), NO_AUDIO("没有可用音频")
}

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>
    data class Failure(val problem: Problem, val code: Int? = null) : ApiResult<Nothing> {
        val message get() = problem.label + (code?.let { "（$it）" } ?: "")
    }
}

internal class ApiException(val problem: Problem, val code: Int? = null) : Exception(problem.label)
