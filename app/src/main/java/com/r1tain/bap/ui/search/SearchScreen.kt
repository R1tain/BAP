package com.r1tain.bap.ui.search

import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.r1tain.bap.api.model.*
import com.r1tain.bap.player.model.*
import com.r1tain.bap.player.service.PlaybackService
import com.r1tain.bap.player.service.searchTerm
import com.r1tain.bap.ui.components.*

@Composable
internal fun SearchScreen(service: PlaybackService, input: String, edit: (String) -> Unit, playing: () -> Unit) {
    val catalog by service.catalog.collectAsStateWithLifecycle()
    val engine = service.engine
    val context = LocalContext.current
    var adding by remember { mutableStateOf<List<Track>?>(null) }
    val history by service.searchHistory.collectAsStateWithLifecycle()
    val active = catalog.items != null || catalog.message.isNotEmpty() || catalog.loading
    val queryButton = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun dismissKeyboard() {
        keyboard?.hide()
        focus.clearFocus(force = true)
    }
    fun clear() {
        edit("")
        dismissKeyboard()
        service.clearSearch()
    }
    androidx.activity.compose.BackHandler(catalog.canGoBack || active) {
        if (catalog.canGoBack) service.back() else clear()
    }
    fun submit(value: String = input) {
        val term = searchTerm(value) ?: return clear()
        edit(term)
        dismissKeyboard()
        service.browse(term)
    }
    (catalog.adding ?: adding)?.let { tracks ->
        AddDialog(engine, tracks) {
            adding = null
            service.dismissAddDialog()
        }
    }
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, {
                edit(it)
                if (it.isEmpty()) service.clearSearch()
            }, Modifier.weight(1f).onPreviewKeyEvent {
                if (it.key != Key.Enter && it.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                if (it.type == KeyEventType.KeyUp) {
                    submit()
                    queryButton.requestFocus()
                }
                true
            }, singleLine = true,
                placeholder = { Label("关键词、BV 号或链接") },
                trailingIcon = if (input.isNotEmpty() || active) {
                    { IconButton(::clear) { Icon(Icons.Default.Close, "清空") } }
                } else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }))
            Button({ submit() }, Modifier.focusRequester(queryButton).height(56.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                Label("查询")
            }
        }
        if (catalog.loading) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(catalog.message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(service::cancelList) { Label("取消读取") }
            }
        }
        key(catalog.query, catalog.page) {
            LazyColumn(contentPadding = PaddingValues(vertical = 12.dp)) {
                if (catalog.canGoBack) item {
                    TextButton(service::back) { Label("返回上一级") }
                }
                if (!catalog.loading && catalog.message.isNotEmpty()) item { Text(catalog.message) }
                when (val list = catalog.items) {
                    is Listing.Results -> {
                        if (list.videos.isEmpty()) item { Text("没有匹配的视频") }
                        items(list.videos) { video ->
                            Row(Modifier.fillMaxWidth().clickable {
                                service.browse(video.bvid, video = video)
                            }.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Cover(service, video.cover, Modifier.size(72.dp, 52.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(video.author, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary, maxLines = 1)
                                }
                                if (video.seasonId > 0) {
                                    TextButton({ service.collection(PublicList(video.seasonId, video.mid, "视频合集", false, 0)) },
                                        contentPadding = PaddingValues(horizontal = 8.dp)) {
                                        Label("合集")
                                    }
                                } else if (video.mid > 0) {
                                    TextButton({ service.directory(video.mid) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Label("合集/系列") }
                                }
                            }
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (catalog.page > 1) TextButton({ service.browse(catalog.query, catalog.page - 1) }) { Label("上一页") }
                                if (list.more) TextButton({ service.browse(catalog.query, catalog.page + 1) }) { Label("下一页") }
                            }
                        }
                    }
                    is Listing.Directory -> {
                        item { Text("UP 主的合集和系列", style = MaterialTheme.typography.titleMedium) }
                        if (list.lists.isEmpty()) item { Text("暂无公开列表") }
                        items(list.lists) { info ->
                            Text("${info.kind} · ${info.title}（${info.count}）",
                                Modifier.fillMaxWidth().clickable { service.collection(info) }.padding(vertical = 14.dp))
                        }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (catalog.page > 1) TextButton({ service.directory(list.mid, catalog.page - 1, false) }) { Label("上一页") }
                                if (list.more) TextButton({ service.directory(list.mid, catalog.page + 1, false) }) { Label("下一页") }
                            }
                        }
                    }
                    is Listing.Collection -> collection(service, list.list, catalog.loading)
                    is Listing.Parts -> {
                        val video = list.tracks.first().video
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (video.cover.isNotBlank()) Cover(service, video.cover, Modifier.size(72.dp, 52.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(video.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleMedium)
                                    Text(video.author, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        if (list.tracks.size > 1) item {
                            BatchActions(!catalog.loading, play = {
                                engine.select(Queue(list.tracks, 0, engine.state.value.queue?.mode ?: Mode.ORDER))
                                playing()
                            }, enqueue = { service.enqueueAll(list.tracks) }, add = { adding = list.tracks })
                        }
                        if (video.mid > 0) item {
                            TextButton({ service.directory(video.mid) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Label("UP 主的全部合集和系列") }
                        }
                        itemsIndexed(list.tracks) { index, track ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                val label = if (list.tracks.size == 1 && video.title != video.bvid) "播放本集"
                                    else "播放 P${track.page}　${track.part}"
                                Text(label, Modifier.weight(1f).clickable {
                                    engine.select(Queue(list.tracks, index, engine.state.value.queue?.mode ?: Mode.ORDER))
                                    playing()
                                }.padding(vertical = 16.dp),
                                    color = if (index == list.selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                                TextButton({ engine.enqueue(track) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Label("+ 队列") }
                                TextButton({ adding = listOf(track) }, contentPadding = PaddingValues(horizontal = 8.dp)) { Label("+ 歌单") }
                            }
                        }
                        catalog.related?.let { collection(service, it, catalog.loading, video.bvid) }
                    }
                    null -> if (!active) {
                        item {
                            FilledTonalButton({
                                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                                val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                                if (text.isNullOrBlank()) Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                                else submit(text)
                            }) {
                                Icon(Icons.Default.ContentPaste, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Label("粘贴链接并查询")
                            }
                        }
                        if (history.isEmpty()) item {
                            Text("输入关键词搜索，或粘贴 B 站链接 / BV 号", Modifier.padding(top = 12.dp))
                        } else {
                            item {
                                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                    Text("搜索历史", style = MaterialTheme.typography.titleMedium)
                                    TextButton(service::clearSearchHistory) { Label("清空") }
                                }
                            }
                            items(history, key = { it }) { term ->
                                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                                    Box(Modifier.weight(1f).clickable { submit(term) }.heightIn(min = 48.dp),
                                        contentAlignment = Alignment.CenterStart) { Label(term) }
                                    IconButton({ service.removeSearchHistory(term) }) {
                                        Icon(Icons.Default.Close, "删除历史记录", Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.collection(service: PlaybackService, list: VideoList, loading: Boolean, current: String? = null) {
    val index = list.videos.indexOfFirst { it.bvid == current }
    item {
        HorizontalDivider(Modifier.padding(vertical = 10.dp))
        Text("${list.info.kind} · ${list.info.title}", style = MaterialTheme.typography.titleMedium)
        Text(if (index < 0) "共 ${list.videos.size} 个视频" else "当前第 ${index + 1} 个，共 ${list.videos.size} 个视频")
        BatchActions(!loading && list.videos.isNotEmpty(), play = { service.playList(list, 0) },
            enqueue = { service.enqueueList(list) }, add = { service.addList(list) },
            fromCurrent = if (index > 0) ({ service.playList(list, index) }) else null)
    }
    itemsIndexed(list.videos) { i, video ->
        Text("${i + 1}　${video.title}", Modifier.fillMaxWidth()
            .clickable { service.browse(video.bvid, video = video) }.padding(vertical = 12.dp),
            color = if (i == index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun BatchActions(enabled: Boolean, play: () -> Unit, enqueue: () -> Unit, add: () -> Unit,
                         fromCurrent: (() -> Unit)? = null) {
    @Composable
    fun RowScope.Action(label: String, click: () -> Unit) {
        TextButton(click, Modifier.weight(1f), enabled = enabled, contentPadding = PaddingValues(0.dp)) {
            Label(label)
        }
    }
    Column {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            Action("播放全部", play)
            if (fromCurrent != null) Action("从当前连播", fromCurrent)
            else {
                Action("全部加队列", enqueue)
                Action("全部加歌单", add)
            }
        }
        if (fromCurrent != null) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
            Action("全部加队列", enqueue)
            Action("全部加歌单", add)
        }
    }
}
