package com.r1tain.bap.ui.playlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.r1tain.bap.player.cache.downloadKey
import com.r1tain.bap.player.engine.PlaybackEngine
import com.r1tain.bap.player.model.Queue
import com.r1tain.bap.ui.components.*

@Composable
internal fun PlaylistScreen(engine: PlaybackEngine, playing: () -> Unit) {
    val library by engine.library.collectAsStateWithLifecycle()
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val name = selection
    val tracks = library.lists[name]
    BackHandler(name != null) { selection = null }
    if (creating) AddDialog(engine, null) { creating = false }
    if (deleting && name != null) AlertDialog(onDismissRequest = { deleting = false },
        title = { Text("删除歌单「$name」？") },
        confirmButton = { TextButton({
            engine.playlist(name) { null }
            deleting = false
            selection = null
        }) { Label("删除") } },
        dismissButton = { TextButton({ deleting = false }) { Label("取消") } })
    key(name) {
        LazyColumn {
            if (name == null || tracks == null) {
                item {
                    FilledTonalButton({ creating = true }) {
                        Icon(Icons.Default.Add, null)
                        Spacer(Modifier.width(6.dp))
                        Label("新建歌单")
                    }
                    if (library.lists.isEmpty()) Text("还没有歌单，点击上方新建歌单，或在搜索/播放页添加歌曲。",
                        Modifier.padding(top = 16.dp))
                }
                items(library.lists.keys.toList()) { title ->
                    Row(Modifier.fillMaxWidth().clickable { selection = title }.padding(vertical = 16.dp),
                        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Label("${library.lists[title]?.size} 首")
                    }
                }
            } else {
                item {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        IconButton({ selection = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton({ engine.select(Queue(tracks, 0)); playing() }, enabled = tracks.isNotEmpty()) {
                            Icon(Icons.Default.PlayCircle, "播放全部")
                        }
                        IconButton({ deleting = true }) { Icon(Icons.Default.DeleteOutline, "删除歌单") }
                    }
                    if (tracks.isNotEmpty()) {
                        val files by engine.downloads.status.collectAsStateWithLifecycle()
                        val downloads = tracks.map { files[downloadKey(it, 30280)] }
                        val count = downloads.count { it?.complete == true }
                        val running = downloads.any { it?.running == true }
                        TextButton({
                            if (running) tracks.forEach { engine.downloads.pause(downloadKey(it, 30280)) }
                            else engine.downloads.startAll(tracks)
                        }, enabled = count < tracks.size) {
                            Label(if (running) "暂停缓存" else "缓存整个歌单")
                        }
                        Text("已缓存 $count / ${tracks.size} 首", style = MaterialTheme.typography.bodySmall)
                        if (downloads.any { it != null && !it.running && !it.complete }) Text("部分曲目未完成，可继续缓存")
                    }
                    if (tracks.isEmpty()) Text("在搜索或播放页添加歌曲。")
                }
                itemsIndexed(tracks) { index, track ->
                    TrackRow(track, false, { engine.select(Queue(tracks, index)); playing() }) { close ->
                        fun move(to: Int) {
                            close()
                            engine.playlist(name) { list ->
                                if (list == tracks) Queue(list, index).move(index, to).tracks else list
                            }
                        }
                        DropdownMenuItem({ Label("上移") }, { move(index - 1) }, enabled = index > 0)
                        DropdownMenuItem({ Label("下移") }, { move(index + 1) }, enabled = index < tracks.lastIndex)
                        DropdownMenuItem({ Label("加入队列") }, { close(); engine.enqueue(track) })
                        DropdownMenuItem({ Label("移除") }, { close(); engine.playlist(name) { it - track } })
                    }
                }
            }
        }
    }
}
