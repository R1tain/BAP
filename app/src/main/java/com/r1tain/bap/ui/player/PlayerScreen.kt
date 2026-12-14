package com.r1tain.bap.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.r1tain.bap.player.cache.downloadKey
import com.r1tain.bap.player.engine.PlaybackEngine
import com.r1tain.bap.player.model.*
import com.r1tain.bap.player.service.PlaybackService
import com.r1tain.bap.ui.components.*
import kotlinx.coroutines.delay

@Composable
internal fun PlayerScreen(service: PlaybackService) {
    val engine = service.engine
    val state by engine.state.collectAsStateWithLifecycle()
    val queue = state.queue
    if (queue == null) {
        Text("尚未选择歌曲，请从搜索页或歌单开始播放。")
        return
    }
    val minutes by engine.timer.minutes.collectAsStateWithLifecycle()
    var timer by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    if (adding) AddDialog(engine, queue.current) { adding = false }
    if (timer) TimerDialog { value ->
        timer = false
        if (value != -1) engine.timer.schedule(value)
    }
    val track = queue.current
    val files by engine.downloads.status.collectAsStateWithLifecycle()
    val download = files[downloadKey(track, state.quality ?: 0)]
    val status = buildList {
        if (state.phase in listOf(Phase.RESOLVING, Phase.BUFFERING, Phase.RECOVERING, Phase.ERROR)) {
            add(state.phase.label)
            if (state.message.isNotBlank()) add(state.message)
        }
        if (state.storageError.isNotBlank()) add(state.storageError)
        minutes?.let { add(if (it == 0) "播完当前后暂停" else "定时剩余 $it 分钟") }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val gap = if (maxHeight < 520.dp) 4.dp else 12.dp
        val viewportHeight = constraints.maxHeight
        Layout(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), content = {
            Cover(service, track.video.cover, Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Column {
                    Text(track.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        val author = track.video.author.takeIf { it.isNotBlank() }?.plus(" · ").orEmpty()
                        Text("$author${queue.index + 1} / ${queue.tracks.size}", Modifier.weight(1f), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Choices("音质", state.quality, state.available, ::qualityLabel, engine::quality)
                        Choices("倍速", state.speed, listOf(0.75f, 1f, 1.25f, 1.5f, 2f),
                            { "${it}×" }, engine::speed, active = state.speed != 1f)
                    }
                    if (status.isNotEmpty()) Text(status.joinToString(" · "),
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }
                Column { Progress(engine, state) }
                Row(Modifier.align(Alignment.CenterHorizontally), Arrangement.spacedBy(28.dp), Alignment.CenterVertically) {
                    IconButton({ engine.skip(-1) }, enabled = queue.step(-1) != null) {
                        Icon(Icons.Default.SkipPrevious, "上一首", Modifier.size(32.dp))
                    }
                    FilledIconButton({ engine.setPlaying(!state.wantsPlay) }, Modifier.size(64.dp)) {
                        when {
                            state.phase == Phase.ERROR -> Icon(Icons.Default.Refresh, "重试", Modifier.size(36.dp))
                            state.wantsPlay -> Icon(Icons.Default.Pause, "暂停", Modifier.size(36.dp))
                            else -> Icon(Icons.Default.PlayArrow, "播放", Modifier.size(36.dp))
                        }
                    }
                    IconButton({ engine.skip(1) }, enabled = queue.step(1) != null) {
                        Icon(Icons.Default.SkipNext, "下一首", Modifier.size(32.dp))
                    }
                }
                Column {
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                        val color = MaterialTheme.colorScheme.onSurfaceVariant
                        val primary = MaterialTheme.colorScheme.primary
                        val mode = when (queue.mode) {
                            Mode.ORDER -> Icons.Default.Repeat
                            Mode.ONE -> Icons.Default.RepeatOne
                            Mode.SHUFFLE -> Icons.Default.Shuffle
                        }
                        Choices("播放模式", queue.mode, Mode.entries, { it.label }, engine::mode,
                            active = queue.mode != Mode.ORDER, icon = mode)
                        IconButton({ adding = true }) {
                            Icon(Icons.AutoMirrored.Filled.PlaylistAdd, "加入歌单", tint = color)
                        }
                        IconButton({ timer = true }) {
                            Icon(Icons.Default.Timer, "定时关闭", tint = if (minutes == null) color else primary)
                        }
                        DownloadControls(engine.downloads, track, state.quality, download)
                    }
                    if (download != null && !download.complete) DownloadProgress(download, compact = true)
                }
            }
        }) { children, bounds ->
            // 先测量文字和控件，封面使用剩余高度，极小屏保留滚动。
            val controls = children[1].measure(bounds.copy(minHeight = 0))
            val top = gap.roundToPx()
            val height = (viewportHeight - controls.height - top).coerceIn(72.dp.roundToPx(), 240.dp.roundToPx())
            val cover = children[0].measure(bounds.copy(minHeight = height, maxHeight = height))
            layout(bounds.maxWidth, height + top + controls.height) {
                cover.placeRelative(0, 0)
                controls.placeRelative(0, height + top)
            }
        }
    }
}

internal fun qualityLabel(value: Int) = when (value) {
    30280 -> "高音质"
    30232 -> "标准"
    30216 -> "流畅"
    0 -> "默认"
    else -> value.toString()
}

@Composable
private fun TimerDialog(choose: (Int?) -> Unit) {
    var custom by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = { choose(-1) }, title = { Text("定时关闭") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                listOf(15, 30, 45, 60).forEach { TextButton({ choose(it) }) { Label("$it 分钟") } }
                TextButton({ choose(0) }) { Label("播完当前内容后暂停") }
                OutlinedTextField(custom, { custom = it.filter(Char::isDigit).take(4) },
                    label = { Text("自定义 1–1440 分钟") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
            }
        }, confirmButton = {
            TextButton({ choose(custom.toIntOrNull()) }, enabled = custom.toIntOrNull() in 1..1440) { Label("确定") }
        }, dismissButton = { TextButton({ choose(null) }) { Label("关闭定时") } })
}

@Composable
private fun <T : Any> Choices(name: String, current: T?, values: List<T>, label: (T) -> String,
                              choose: (T) -> Unit, active: Boolean = false,
                              icon: androidx.compose.ui.graphics.vector.ImageVector? = null) {
    var open by remember { mutableStateOf(false) }
    val color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Box {
        if (icon != null) {
            IconButton({ open = true }) { Icon(icon, name, tint = color) }
        } else {
            TextButton({ open = true }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = name },
                enabled = current != null && values.isNotEmpty(), contentPadding = PaddingValues(horizontal = 6.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = color)) {
                Label(current?.let(label) ?: name)
            }
        }
        DropdownMenu(open, { open = false }) {
            values.forEach { value ->
                DropdownMenuItem({ Label(label(value)) }, { open = false; choose(value) },
                    trailingIcon = if (value == current) ({ Icon(Icons.Default.Check, "已选中") }) else null)
            }
        }
    }
}

@Composable
private fun Progress(engine: PlaybackEngine, state: Playback) {
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var drag by remember { mutableStateOf<Float?>(null) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(state, owner) {
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            do {
                position = engine.position()
                duration = engine.duration()
                if (state.phase != Phase.PLAYING) break
                delay(1000)
            } while (true)
        }
    }
    fun time(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)
    Slider(drag ?: position.toFloat(), { drag = it }, valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
        enabled = duration > 0 && state.phase in listOf(Phase.PLAYING, Phase.PAUSED),
        onValueChangeFinished = {
            drag?.let { position = it.toLong(); engine.seek(position) }
            drag = null
        })
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Text(time(drag?.toLong() ?: position), style = MaterialTheme.typography.bodySmall, color = color)
        Text(time(duration), style = MaterialTheme.typography.bodySmall, color = color)
    }
}
