package com.r1tain.bap.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.r1tain.bap.api.model.Track
import com.r1tain.bap.player.engine.PlaybackEngine
import com.r1tain.bap.player.service.PlaybackService

@Composable
internal fun Label(text: String) {
    Text(text, textAlign = TextAlign.Center, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun Cover(service: PlaybackService, url: String, modifier: Modifier) {
    var bitmap by remember(url) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(url) {
        bitmap = service.covers.get(url)
    }
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Icon(Icons.Default.MusicNote, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun AddDialog(engine: PlaybackEngine, track: Track?, close: () -> Unit) {
    AddDialog(engine, listOfNotNull(track), close)
}

@Composable
internal fun AddDialog(engine: PlaybackEngine, tracks: List<Track>, close: () -> Unit) {
    val library by engine.library.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    fun add(name: String) {
        engine.addToPlaylist(name, tracks)
        close()
    }
    val title = when (tracks.size) {
        0 -> "新建歌单"
        1 -> "添加到歌单"
        else -> "添加 ${tracks.size} 首到歌单"
    }
    AlertDialog(onDismissRequest = close, title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(input, { input = it.take(60) }, singleLine = true, label = { Text("新歌单名称") })
                if (tracks.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 220.dp)) {
                    items(library.lists.keys.toList()) { name ->
                        TextButton({ add(name) }, Modifier.fillMaxWidth()) { Label(name) }
                    }
                }
            }
        }, confirmButton = {
            TextButton({ add(input.trim()) }, enabled = input.isNotBlank() && input.trim() !in library.lists) {
                Label(if (tracks.isEmpty()) "创建" else "创建并添加")
            }
        }, dismissButton = { TextButton(close) { Label("取消") } })
}

@Composable
internal fun TrackRow(track: Track, selected: Boolean, play: () -> Unit, actions: @Composable ColumnScope.(() -> Unit) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(onClick = play).padding(vertical = 14.dp)) {
            Text(track.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            if (track.video.author.isNotBlank()) Text(track.video.author, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "更多操作") }
            DropdownMenu(menu, { menu = false }) { actions { menu = false } }
        }
    }
}
