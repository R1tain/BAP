package com.r1tain.bap.ui.queue

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.r1tain.bap.api.model.Track
import com.r1tain.bap.player.engine.PlaybackEngine
import com.r1tain.bap.player.model.*
import com.r1tain.bap.ui.components.*

@Composable
internal fun QueueScreen(engine: PlaybackEngine, queue: Queue?, playing: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column {
        TabRow(tab) {
            listOf("待播队列", "最近播放").forEachIndexed { index, title ->
                Tab(tab == index, { tab = index }, text = { Label(title) })
            }
        }
        when {
            tab == 1 -> RecentTracks(engine, playing)
            queue == null -> Text("队列为空，从搜索页或歌单选择内容加入队列。", Modifier.padding(top = 20.dp))
            else -> Upcoming(engine, queue, playing)
        }
    }
}

@Composable
private fun RecentTracks(engine: PlaybackEngine, playing: () -> Unit) {
    val library by engine.library.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf<Track?>(null) }
    adding?.let { AddDialog(engine, it) { adding = null } }
    LazyColumn {
        if (library.history.isEmpty()) item { Text("播放过的内容会显示在这里。", Modifier.padding(top = 20.dp)) }
        itemsIndexed(library.history, key = { _, track -> track.id }) { index, track ->
            TrackRow(track, false, { engine.select(Queue(library.history, index)); playing() }) { close ->
                DropdownMenuItem({ Label("加入队列") }, { close(); engine.enqueue(track) })
                DropdownMenuItem({ Label("添加到歌单") }, { close(); adding = track })
            }
        }
    }
}

@Composable
private fun Upcoming(engine: PlaybackEngine, queue: Queue, playing: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("清空播放队列？") },
        dismissButton = { TextButton({ confirm = false }) { Label("取消") } },
        confirmButton = { TextButton({ confirm = false; engine.clearQueue() }) { Label("清空") } })
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text("共 ${queue.tracks.size} 首")
        TextButton({ confirm = true }) {
            Icon(Icons.Default.DeleteSweep, null)
            Spacer(Modifier.width(4.dp))
            Label("清空")
        }
    }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Mode.entries.forEachIndexed { index, mode ->
            SegmentedButton(selected = queue.mode == mode, onClick = { engine.mode(mode) },
                shape = SegmentedButtonDefaults.itemShape(index, Mode.entries.size),
                modifier = Modifier.heightIn(min = 48.dp), label = { Label(mode.label) })
        }
    }
    LazyColumn {
        itemsIndexed(queue.tracks) { index, track ->
            TrackRow(track, queue.index == index, {
                if (queue.index == index) engine.setPlaying(true) else engine.select(queue.copy(index = index))
                playing()
            }) { close ->
                DropdownMenuItem({ Label("上移") }, { close(); engine.edit(queue.move(index, index - 1)) }, enabled = index > 0)
                DropdownMenuItem({ Label("下移") }, { close(); engine.edit(queue.move(index, index + 1)) }, enabled = index < queue.tracks.lastIndex)
                DropdownMenuItem({ Label("移除") }, { close(); engine.remove(index) })
            }
        }
    }
}
