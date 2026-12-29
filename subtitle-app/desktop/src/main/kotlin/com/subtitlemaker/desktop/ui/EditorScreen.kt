package com.subtitlemaker.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.subtitlemaker.app.audio.AudioNotice
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.BurnInQueue
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleLookup
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.TimeText
import com.subtitlemaker.app.model.displayText
import com.subtitlemaker.app.sync.AnchorScope
import com.subtitlemaker.app.ui.SUBTITLE_MODES
import com.subtitlemaker.desktop.AppContainer
import com.subtitlemaker.desktop.player.PreviewPlayer
import java.io.File
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(app: AppContainer, jobId: Long, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val job by app.store.observe(jobId).collectAsState(null)
    val controller = remember(jobId) { app.editor(jobId) }
    val segments by controller.segments.collectAsState(emptyList())
    val settings by app.settings.settings.collectAsState()
    var mode by remember(settings.defaultMode) { mutableStateOf(settings.defaultMode) }
    val canUndo by controller.canUndo.collectAsState()
    val syncing by controller.syncProgress.collectAsState()
    val message by controller.message.collectAsState()
    val burnRequests by app.burn.queue.requests.collectAsState()
    val burnProgress by app.burn.queue.progress.collectAsState()
    val burnState = BurnInQueue.stateOf(jobId, burnRequests, burnProgress)

    // 작업 정보는 흘러 들어온 뒤에야 알 수 있으므로 동영상 경로가 정해질 때 플레이어를 만든다.
    val videoPath = job?.let { it.videoPath ?: it.sourceUri }
    val player = remember(videoPath) {
        val tools = app.tools()
        val file = videoPath?.let(::File)
        if (tools != null && file != null && file.isFile) PreviewPlayer(tools, file, app.scope) else null
    }
    LaunchedEffect(player) { player?.open() }
    DisposableEffect(player) { onDispose { app.scope.launch { player?.close() } } }
    LaunchedEffect(message) {
        message?.let {
            app.messages.tryEmit(it)
            controller.clearMessage()
        }
    }

    val position by (player?.position ?: remember { kotlinx.coroutines.flow.MutableStateFlow(0L) }).collectAsState()
    val videoDurationMs by (player?.durationMs ?: remember { kotlinx.coroutines.flow.MutableStateFlow(0L) }).collectAsState()
    // 소리가 영상보다 많이 짧으면(잘린 추출·덜 받은 파일 등) 알려 준다. job.durationMs는 꺼낸 소리 길이.
    val audioReport = remember(jobId, job?.durationMs, job?.stage) { app.env.reports.load(jobId) }
    val audioNotice = remember(job?.durationMs, videoDurationMs, audioReport) {
        val j = job
        if (j != null && (audioReport != null || j.stage == Stage.DONE)) AudioNotice.of(j.durationMs, videoDurationMs, audioReport) else null
    }
    val sorted = remember(segments) { segments.sortedBy { it.startMs } }
    val current = SubtitleLookup.at(sorted, position)

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(job?.displayName ?: "", maxLines = 1) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
            actions = {
                SUBTITLE_MODES.forEach { (m, label) ->
                    FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(label) }, modifier = Modifier.padding(end = 6.dp))
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = {
                    scope.launch {
                        try {
                            app.messages.tryEmit("자막을 저장했어요: ${app.saveSrt(jobId, mode).path}")
                        } catch (e: Exception) {
                            app.messages.tryEmit("SRT를 저장하지 못했어요(${e.message})")
                        }
                    }
                }, enabled = segments.isNotEmpty()) { Text("SRT 저장") }
                Spacer(Modifier.width(6.dp))
                if (burnState != null) {
                    OutlinedButton(onClick = { scope.launch { app.burn.cancel(jobId) } }) { Text("만들기 취소") }
                } else {
                    Button(onClick = { scope.launch { app.burn.add(jobId, mode) } }, enabled = segments.isNotEmpty() && job?.stage == Stage.DONE) { Text("자막 입힌 동영상") }
                }
                Spacer(Modifier.width(12.dp))
            },
        )
        burnState?.let {
            Text(it.text(), modifier = Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.primary)
            if (it.running) LinearProgressIndicator(progress = { it.progress }, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp))
        }
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(0.56f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                val noPreview = when {
                    job == null || player != null -> null
                    app.tools() == null -> "동영상 처리 프로그램(ffmpeg)이 없어 미리보기를 할 수 없어요."
                    else -> "원본 동영상을 찾을 수 없어 미리보기를 할 수 없어요.\n옮기거나 지웠다면 자막만 고칠 수 있어요."
                }
                PlayerView(player, noPreview, subtitle = current?.displayText(mode))
                audioNotice?.let {
                    Spacer(Modifier.height(12.dp))
                    AudioNoticeCard(it)
                }
                Spacer(Modifier.height(12.dp))
                SyncPanel(
                    canUndo = canUndo,
                    syncing = syncing,
                    onShift = controller::shift,
                    onAuto = controller::autoSync,
                    onCancelAuto = controller::cancelAutoSync,
                    onUndo = controller::undo,
                )
            }
            SegmentList(
                segments = sorted,
                current = current,
                mode = mode,
                positionMs = position,
                playing = player?.playing?.collectAsState()?.value == true,
                onSeek = { ms -> scope.launch { player?.seek(ms) } },
                onAnchor = { index, s -> controller.anchor(index, position, s) },
                onEdit = { index, source, korean, start, end ->
                    controller.updateText(index, source, korean)
                    if (start != null && end != null) controller.updateTimes(index, start, end)
                },
                onDelete = controller::delete,
                modifier = Modifier.weight(0.44f).fillMaxHeight(),
            )
        }
    }
}

/** "소리가 영상보다 짧아요" 같은 소리 추출 안내. 경고가 있으면 눈에 띄는 색으로, 진단 기록은 작게 덧붙인다. */
@Composable
private fun AudioNoticeCard(notice: AudioNotice) {
    val warn = notice.warning != null
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (warn) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            notice.warning?.let {
                Text("⚠ 소리 확인이 필요해요", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                Spacer(Modifier.height(4.dp))
                Text(it, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
            }
            if (notice.details.isNotEmpty()) {
                if (warn) Spacer(Modifier.height(8.dp))
                notice.details.forEach { d ->
                    Text(
                        "• $d",
                        style = MaterialTheme.typography.bodySmall,
                        color = (if (warn) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant).copy(alpha = 0.9f),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlayerView(player: PreviewPlayer?, noPreview: String?, subtitle: String?) {
    val scope = rememberCoroutineScope()
    Card(colors = CardDefaults.cardColors(containerColor = Color.Black), modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f), contentAlignment = Alignment.Center) {
            val frame = player?.frame?.collectAsState()?.value
            if (frame != null) {
                val bitmap = remember(frame) { frame.toComposeImageBitmap() }
                Image(bitmap, null, Modifier.fillMaxSize())
            } else {
                Text(noPreview ?: "불러오는 중…", color = Color.White, textAlign = TextAlign.Center)
            }
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    color = Color.White,
                    fontSize = 18.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp, start = 24.dp, end = 24.dp)
                        .background(Color(0xAA000000)).padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
    if (player == null) return
    val playing by player.playing.collectAsState()
    val position by player.position.collectAsState()
    val duration by player.durationMs.collectAsState()
    var dragging by remember { mutableStateOf<Float?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
        FilledTonalButton(onClick = { scope.launch { player.toggle() } }) { Text(if (playing) "❚❚ 멈춤" else "▶ 재생") }
        TextButton(onClick = { scope.launch { player.seek(position - 5000) } }) { Text("−5초") }
        TextButton(onClick = { scope.launch { player.seek(position + 5000) } }) { Text("+5초") }
        Spacer(Modifier.width(8.dp))
        Text("${TimeText.format(position).substringBeforeLast(',')} / ${TimeText.format(duration).substringBeforeLast(',')}", style = MaterialTheme.typography.labelLarge)
    }
    Slider(
        value = dragging ?: if (duration > 0) position.toFloat() / duration else 0f,
        onValueChange = { dragging = it },
        onValueChangeFinished = {
            val v = dragging
            dragging = null
            if (v != null) scope.launch { player.seek((v * duration).toLong()) }
        },
    )
}

@Composable
private fun SyncPanel(canUndo: Boolean, syncing: SyncStatus?, onShift: (Long) -> Unit, onAuto: () -> Unit, onCancelAuto: () -> Unit, onUndo: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("싱크 맞추기", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("자막 전체를 옮기기 (자막이 늦게 뜨면 ‘빠르게’)", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                listOf(-1000L to "1초 빠르게", -100L to "0.1초 빠르게", 100L to "0.1초 늦게", 1000L to "1초 늦게").forEach { (ms, label) ->
                    OutlinedButton(onClick = { onShift(ms) }) { Text(label) }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            if (syncing != null) {
                Text(syncing.text)
                syncing.fraction?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) }
                    ?: LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
                TextButton(onClick = onCancelAuto) { Text("자동 맞추기 멈추기") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = onAuto) { Text("말소리에 자동으로 맞추기") }
                    OutlinedButton(onClick = onUndo, enabled = canUndo) { Text("되돌리기") }
                }
                Text(
                    "한 줄만 어긋나면: 영상을 틀어 대사가 시작될 때 그 줄의 ◎를 누르세요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun SegmentList(
    segments: List<Segment>,
    current: Segment?,
    mode: SubtitleMode,
    positionMs: Long,
    playing: Boolean,
    onSeek: (Long) -> Unit,
    onAnchor: (Int, AnchorScope) -> Unit,
    onEdit: (index: Int, source: String, korean: String?, start: Long?, end: Long?) -> Unit,
    onDelete: (Int) -> Unit,
    modifier: Modifier,
) {
    val listState = rememberLazyListState()
    val currentPos = segments.indexOfFirst { it.index == current?.index }
    LaunchedEffect(currentPos, playing) {
        if (playing && currentPos >= 0) listState.animateScrollToItem((currentPos - 2).coerceAtLeast(0))
    }
    var editing by remember { mutableStateOf<Segment?>(null) }
    var deleting by remember { mutableStateOf<Segment?>(null) }
    Card(modifier) {
        Text("자막 ${segments.size}줄", fontWeight = FontWeight.Bold, modifier = Modifier.padding(14.dp, 12.dp, 14.dp, 4.dp))
        if (segments.isEmpty()) {
            Text("아직 자막이 없어요.", modifier = Modifier.padding(14.dp))
            return@Card
        }
        LazyColumn(state = listState) {
            itemsIndexed(segments, key = { _, s -> s.index }) { _, seg ->
                val isCurrent = seg.index == current?.index
                var anchorMenu by remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (isCurrent) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable { onSeek(seg.startMs) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${TimeText.format(seg.startMs)} → ${TimeText.format(seg.endMs)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (mode != SubtitleMode.KOREAN || seg.korean == null) Text(seg.source, style = MaterialTheme.typography.bodySmall)
                        val korean = seg.korean
                        if (mode != SubtitleMode.SOURCE) {
                            if (korean != null) Text(korean, style = MaterialTheme.typography.bodyLarge) else Text("번역 없음", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Box {
                        TextButton(onClick = { anchorMenu = true }) { Text("◎", fontSize = 22.sp) }
                        DropdownMenu(expanded = anchorMenu, onDismissRequest = { anchorMenu = false }) {
                            val at = TimeText.format(positionMs)
                            Text("지금 재생 위치($at)에 이 줄이 뜨게", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                            DropdownMenuItem(text = { Text("이 줄부터 끝까지 함께 옮기기") }, onClick = { anchorMenu = false; onAnchor(seg.index, AnchorScope.FROM_HERE) })
                            DropdownMenuItem(text = { Text("자막 전체를 함께 옮기기") }, onClick = { anchorMenu = false; onAnchor(seg.index, AnchorScope.EVERYTHING) })
                            DropdownMenuItem(text = { Text("이 줄만 옮기기") }, onClick = { anchorMenu = false; onAnchor(seg.index, AnchorScope.ONLY_THIS) })
                        }
                    }
                    IconButton(onClick = { editing = seg }) { Icon(Icons.Default.Edit, "고치기") }
                    IconButton(onClick = { deleting = seg }) { Icon(Icons.Default.Delete, "지우기") }
                }
                HorizontalDivider()
            }
        }
    }

    editing?.let { seg ->
        var source by remember(seg) { mutableStateOf(seg.source) }
        var korean by remember(seg) { mutableStateOf(seg.korean.orEmpty()) }
        var start by remember(seg) { mutableStateOf(TimeText.format(seg.startMs)) }
        var end by remember(seg) { mutableStateOf(TimeText.format(seg.endMs)) }
        val startMs = TimeText.parse(start)
        val endMs = TimeText.parse(end)
        val timesOk = startMs != null && endMs != null && endMs > startMs
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("자막 고치기") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(start, { start = it }, label = { Text("시작") }, isError = startMs == null, modifier = Modifier.weight(1f))
                        OutlinedTextField(end, { end = it }, label = { Text("끝") }, isError = !timesOk, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(source, { source = it }, label = { Text("원문") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(korean, { korean = it }, label = { Text("한국어") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = timesOk, onClick = {
                    onEdit(seg.index, source, korean.ifBlank { null }, startMs, endMs)
                    editing = null
                }) { Text("저장") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("취소") } },
        )
    }
    deleting?.let { seg ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("이 줄을 지울까요?") },
            text = { Text(seg.korean ?: seg.source) },
            confirmButton = { TextButton(onClick = { onDelete(seg.index); deleting = null }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("취소") } },
        )
    }
}
