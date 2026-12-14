package com.r1tain.bap.api.resolver

import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build

internal object AudioDecoders {
    private val decoders by lazy {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { codec ->
            !codec.isEncoder && if (Build.VERSION.SDK_INT >= 29) codec.isHardwareAccelerated
            else codec.name.lowercase().let { name ->
                // 26–28 没有硬件标记，排除系统软件实现。
                (name.startsWith("omx.") || name.startsWith("c2.")) &&
                    !name.startsWith("omx.google.") && !name.startsWith("c2.android.") &&
                    !name.startsWith("c2.google.") && ".sw." !in name
            }
        }
    }

    fun supports(mime: String, format: MediaFormat? = null): Boolean = try {
        decoders.any { codec ->
            codec.supportedTypes.any { it.equals(mime, true) } &&
                (format == null || codec.getCapabilitiesForType(mime).isFormatSupported(format))
        }
    } catch (e: RuntimeException) {
        android.util.Log.w("BAP", "decoder query $mime ${e.javaClass.simpleName}")
        false
    }
}

internal fun audioMime(codec: String, quality: Int): String? = when (codec.trim().lowercase()) {
    "flac", "audio/flac" -> "audio/flac"
    "ec-3", "eac3", "ec3", "audio/eac3" -> "audio/eac3"
    "ac-3", "ac3", "audio/ac3" -> "audio/ac3"
    "ec+3", "eac3-joc", "audio/eac3-joc" -> "audio/eac3-joc"
    "ac-4", "ac4" -> "audio/ac4"
    "" -> when (quality) {
        30251 -> "audio/flac"
        30250 -> "audio/eac3"
        else -> null
    }
    else -> null
}
