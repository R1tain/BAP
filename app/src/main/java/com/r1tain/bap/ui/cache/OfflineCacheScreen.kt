package com.r1tain.bap.ui.cache

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.r1tain.bap.MainActivity
import com.r1tain.bap.player.engine.PlaybackEngine
import com.r1tain.bap.ui.components.Label
import com.r1tain.bap.ui.player.DownloadProgress
import com.r1tain.bap.ui.player.qualityLabel
import com.r1tain.bap.ui.player.size

@Composable
internal fun OfflineCacheScreen(engine: PlaybackEngine, playing: () -> Unit) {
    val activity = LocalActivity.current as? MainActivity
    val downloads = engine.downloads
    val files by downloads.status.collectAsStateWithLifecycle()
    val automatic by engine.automaticBytes.collectAsStateWithLifecycle()
    val library by engine.library.collectAsStateWithLifecycle()
    LaunchedEffect(engine) { engine.refreshCache() }
    LazyColumn(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
        item {
            Text("自动缓存 ${size(automatic)}", style = MaterialTheme.typography.titleMedium)
            TextButton({ engine.refreshCache(clear = true) }) {
                Icon(Icons.Default.CleaningServices, null)
                Spacer(Modifier.width(6.dp))
                Label("清理自动缓存")
            }
            Text("保留当前正在播放的音频", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("已缓存 ${files.size} 项 · ${size(files.values.sumOf { it.bytes })}",
                Modifier.padding(top = 24.dp), style = MaterialTheme.typography.titleMedium)
        }
        items(files.entries.sortedBy { it.key }, key = { it.key }) { (key, entry) ->
            val quality = key.substringAfterLast('-').toInt()
            val track = entry.track ?: library.history.firstOrNull { key.startsWith("${it.video.bvid}-${it.cid}-") }
                ?: downloads.trackFor(key)
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = entry.complete) {
                engine.playDownload(track, quality)
                playing()
            }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (entry.complete) Icon(Icons.Default.PlayCircle, "播放缓存")
                Text(track.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Label(qualityLabel(quality))
            }
            DownloadProgress(entry)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                TextButton({
                    when {
                        entry.complete -> activity?.exportAudio(key, entry.extension)
                        entry.running -> downloads.pause(key)
                        else -> downloads.start(track, quality)
                    }
                }) {
                    Label(when {
                        entry.complete -> "导出 ${entry.extension.uppercase()}"
                        entry.running -> "暂停下载"
                        else -> "继续下载"
                    })
                }
                TextButton({ downloads.remove(key) }) {
                    Label(if (entry.complete) "删除缓存" else "取消下载")
                }
            }
        }
    }
}
