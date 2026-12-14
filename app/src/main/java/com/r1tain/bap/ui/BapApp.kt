package com.r1tain.bap.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.r1tain.bap.MainActivity
import com.r1tain.bap.player.service.PlaybackService
import com.r1tain.bap.ui.cache.OfflineCacheScreen
import com.r1tain.bap.ui.components.Label
import com.r1tain.bap.ui.player.PlayerScreen
import com.r1tain.bap.ui.playlist.PlaylistScreen
import com.r1tain.bap.ui.queue.QueueScreen
import com.r1tain.bap.ui.search.SearchScreen

@Composable
internal fun BapApp(service: PlaybackService, sharedText: String?, consumed: () -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    var showOfflineCache by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf(service.catalog.value.query) }
    LaunchedEffect(service, sharedText) {
        if (sharedText != null) {
            showOfflineCache = false
            input = sharedText
            page = 0
            service.browse(sharedText)
            consumed()
        }
    }
    val pages = listOf("搜索", "歌单", "队列", "播放")
    val icons = listOf(Icons.Default.Search, Icons.Default.Favorite, Icons.AutoMirrored.Filled.List, Icons.Default.PlayArrow)
    val holder = rememberSaveableStateHolder()
    val state by service.engine.state.collectAsStateWithLifecycle()
    val playing = { showOfflineCache = false; page = 3 }
    val back = { showOfflineCache = false }
    BackHandler(enabled = showOfflineCache, onBack = back)
    MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFF95B4), background = Color.Black,
        surface = Color.Black, primaryContainer = Color(0xFF552B3A), secondaryContainer = Color(0xFF512435))) {
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Column(Modifier.safeDrawingPadding().imePadding()) {
                if (showOfflineCache) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                        Text("离线缓存管理", style = MaterialTheme.typography.titleLarge)
                    }
                    OfflineCacheScreen(service.engine, playing)
                    return@Column
                }
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(pages[page], style = MaterialTheme.typography.headlineMedium)
                    ToolsMenu { showOfflineCache = true }
                }
                Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 18.dp)) {
                    holder.SaveableStateProvider(page) {
                        when (page) {
                            0 -> SearchScreen(service, input, { input = it }, playing)
                            1 -> PlaylistScreen(service.engine, playing)
                            2 -> QueueScreen(service.engine, state.queue, playing)
                            else -> PlayerScreen(service)
                        }
                    }
                }
                val queue = state.queue
                if (queue != null && page != 3) {
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().clickable(onClick = playing)
                        .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(queue.current.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton({ service.engine.setPlaying(!state.wantsPlay) }) {
                            Icon(if (state.wantsPlay) Icons.Default.Pause else Icons.Default.PlayArrow,
                                if (state.wantsPlay) "暂停" else "播放")
                        }
                    }
                }
                NavigationBar(containerColor = Color.Black, windowInsets = WindowInsets(0)) {
                    pages.forEachIndexed { index, title ->
                        NavigationBarItem(page == index, { page = index },
                            { Icon(icons[index], contentDescription = null) }, label = { Label(title) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolsMenu(openCache: () -> Unit) {
    val activity = LocalActivity.current as? MainActivity
    val version = remember(activity) {
        activity?.packageManager?.getPackageInfo(activity.packageName, 0)?.versionName.orEmpty()
    }
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "更多工具") }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Label("离线缓存管理") }, { menu = false; openCache() },
                leadingIcon = { Icon(Icons.Default.Download, null) })
            DropdownMenuItem({ Label("备份歌单") }, { menu = false; activity?.backupPlaylists() },
                leadingIcon = { Icon(Icons.Default.Backup, null) })
            DropdownMenuItem({ Label("恢复歌单") }, { menu = false; activity?.restorePlaylists() },
                leadingIcon = { Icon(Icons.Default.Restore, null) })
            DropdownMenuItem({ Label("导出播放日志") }, { menu = false; activity?.exportLog() },
                leadingIcon = { Icon(Icons.Default.FileUpload, null) })
            HorizontalDivider()
            Text("Bap v$version", Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}
