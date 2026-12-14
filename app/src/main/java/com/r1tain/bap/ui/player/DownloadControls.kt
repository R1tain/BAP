package com.r1tain.bap.ui.player

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.r1tain.bap.MainActivity
import com.r1tain.bap.api.model.Track
import com.r1tain.bap.player.cache.*
import com.r1tain.bap.ui.components.Label

internal fun size(bytes: Long) = "%.1f MB".format(bytes / 1_000_000.0)

@Composable
internal fun DownloadProgress(state: Download, compact: Boolean = false) {
    if (state.running) {
        if (state.total > 0) {
            LinearProgressIndicator(progress = { state.bytes.toFloat() / state.total }, Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    if (compact && (state.running || state.message.isBlank())) return
    val prefix = if (state.complete) "已缓存" else "已下载"
    Text("$prefix ${size(state.bytes)}  ${state.message}".trimEnd(), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun DownloadControls(downloads: Downloads, track: Track, quality: Int?, state: Download?) {
    val activity = LocalActivity.current as? MainActivity
    val key = downloadKey(track, quality ?: 0)
    var menu by remember(key) { mutableStateOf(false) }
    Box {
        IconButton({
            when {
                state?.complete == true -> menu = true
                state?.running == true -> downloads.pause(key)
                quality != null -> downloads.start(track, quality)
            }
        }, enabled = quality != null && quality != 0, colors = IconButtonDefaults.iconButtonColors(
            contentColor = if (state?.complete == true || state?.running == true) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant
        )) {
            when {
                state == null -> Icon(Icons.Default.Download, "缓存")
                state.complete -> Icon(Icons.Default.DownloadDone, "已缓存")
                state.running -> Icon(Icons.Default.PauseCircleOutline, "暂停缓存")
                else -> Icon(Icons.Default.Downloading, "继续缓存")
            }
        }
        if (state?.complete == true) DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Label("导出 ${state.extension.uppercase()}") }, {
                menu = false
                activity?.exportAudio(key, state.extension)
            })
            DropdownMenuItem({ Label("删除缓存") }, { menu = false; downloads.remove(key) },
                leadingIcon = { Icon(Icons.Default.DeleteOutline, null) })
        }
    }
}
