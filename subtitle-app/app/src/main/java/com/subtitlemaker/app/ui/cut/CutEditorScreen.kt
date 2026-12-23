@file:OptIn(ExperimentalMaterial3Api::class)

package com.subtitlemaker.app.ui.cut

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.subtitlemaker.app.app
import com.subtitlemaker.app.cut.CutClip
import com.subtitlemaker.app.cut.CutLook
import com.subtitlemaker.app.cut.CutOutput
import com.subtitlemaker.app.cut.LookEffects
import com.subtitlemaker.app.cut.CutSave
import com.subtitlemaker.app.cut.CutScheduler
import com.subtitlemaker.app.cut.CutSort
import com.subtitlemaker.app.cut.CutSource
import com.subtitlemaker.app.cut.CutSubtitle
import com.subtitlemaker.app.cut.CutSubtitles
import com.subtitlemaker.app.cut.CutTimeline
import com.subtitlemaker.app.export.SrtExporter
import com.subtitlemaker.app.export.SrtFileName
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleLookup
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.ui.player.SubtitleText
import com.subtitlemaker.app.ui.AppIcons
import com.subtitlemaker.app.ui.ToolText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 첫 화면의 "동영상 편집": 여러 동영상을 골라 자르고(구간 지우기·나누기), 순서를 바꾸고, 이어서 저장한다. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun CutEditorScreen(projectId: Long?, onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: CutEditorViewModel = viewModel(key = "cut-$projectId") { CutEditorViewModel(context.app, projectId) }
    val title by vm.title.collectAsStateWithLifecycle()
    val missing by vm.missing.collectAsStateWithLifecycle()
    val sources by vm.sources.collectAsStateWithLifecycle()
    val clips by vm.clips.collectAsStateWithLifecycle()
    val markStart by vm.markStart.collectAsStateWithLifecycle()
    val markEnd by vm.markEnd.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val canUndo by vm.canUndo.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val making by CutScheduler.progress.collectAsStateWithLifecycle()
    val pending by CutScheduler.pending.collectAsStateWithLifecycle()
    val subtitles by vm.subtitles.collectAsStateWithLifecycle()
    val subtitleJobs by vm.subtitleJobs.collectAsStateWithLifecycle()
    val subtitleStatus by vm.subtitleStatus.collectAsStateWithLifecycle()
    val look by vm.look.collectAsStateWithLifecycle()
    val settings by context.app.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val snackbar = remember { SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var askSave by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(0) }
    var askAuto by remember { mutableStateOf(false) }
    /** 고치는 중인 자막: 결과 위 시각과 글. 새 줄이면 [EditLine.sub]가 null. */
    var editing by remember { mutableStateOf<EditLine?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> vm.add(uris) }
    val placed = remember(clips, subtitles) { CutSubtitles.placed(clips, subtitles) }
    val shown = remember(placed) { placed.map { Segment(it.line.index, it.line.startMs, it.line.endMs, it.line.text) } }
    val saveSrt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        if (uri != null) {
            scope.launch {
                vm.message.value = try {
                    SrtExporter(context).write(uri, vm.timelineSegments(), SubtitleMode.SOURCE)
                    "SRT로 저장했어요(자막 ${shown.size}줄, 이어 붙인 결과 동영상 시각)."
                } catch (e: Exception) {
                    "SRT를 저장하지 못했어요: ${e.message}"
                }
            }
        }
    }

    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(player) { onDispose { player.release() } }
    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    val total = CutTimeline.total(clips)

    // 미리보기에 보일 화질(밝기·대비·채도·선명도). 막대를 움직이는 동안 매번 다시 만들지 않게 잠깐 기다렸다가 바꾼다.
    var previewLook by remember { mutableStateOf(CutLook()) }
    var appliedLook by remember { mutableStateOf(CutLook()) }
    LaunchedEffect(look) {
        delay(350)
        previewLook = look.copy(upscale = null)
    }

    // 조각이나 화질이 바뀌면 재생 목록을 다시 만들고, 보던 자리(결과 동영상 위의 시각)로 돌아간다.
    LaunchedEffect(clips, sources, previewLook) {
        if (previewLook != appliedLook) {
            // 효과는 재생기를 멈춘 뒤에 바꾼다(재생 중에 바꾸면 화면이 그대로인 기기가 있다).
            val wasPlaying = player.isPlaying
            player.stop()
            runCatching { player.setVideoEffects(LookEffects.of(previewLook)) }
            appliedLook = previewLook
            player.playWhenReady = wasPlaying
        }
        // 불러온 편집이면 처음 한 번은 지난번에 보던 자리로.
        val resume = if (clips.isNotEmpty()) vm.startPositionMs.value?.also { vm.startPositionMs.value = null } else null
        val keep = (resume ?: position).coerceAtMost(total)
        position = keep
        player.setMediaItems(clips.map { mediaItem(sources, it) })
        player.prepare()
        CutTimeline.locate(clips, keep)?.let { player.seekTo(it.index, it.offsetMs) }
    }
    val latestClips by rememberUpdatedState(clips)
    LaunchedEffect(player) {
        while (true) {
            val list = latestClips
            val idx = player.currentMediaItemIndex
            if (idx in list.indices && player.playbackState != androidx.media3.common.Player.STATE_IDLE) {
                position = CutTimeline.startOf(list, idx) + player.currentPosition
                vm.rememberPosition(position)
            }
            playing = player.isPlaying
            delay(100)
        }
    }
    fun seek(ms: Long) {
        CutTimeline.locate(clips, ms)?.let { player.seekTo(it.index, it.offsetMs) }
        position = ms.coerceIn(0, total)
        vm.rememberPosition(position)
    }

    // 앱을 내리거나 화면을 나가면 보던 위치까지 바로 저장한다.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                player.pause()
                vm.saveNow()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            vm.saveNow()
        }
    }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.message.value = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") } },
                actions = {
                    TextButton(onClick = vm::undo, enabled = canUndo) { Text("되돌리기") }
                    IconButton(onClick = { pick.launch(arrayOf("video/*")) }) { Icon(Icons.Filled.Add, contentDescription = "동영상 더 넣기") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (clips.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    making?.let { p ->
                        Text("만드는 중 ${(p * 100).toInt()}%" + if (pending > 1) " · 기다리는 것 ${pending - 1}개" else "", style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
                    }
                    Button(onClick = { player.pause(); askSave = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("저장하기 · 조각 ${clips.size}개 · ${ToolText.length(total)}")
                    }
                }
            }
        },
    ) { padding ->
        if (clips.isEmpty()) {
            Empty(Modifier.padding(padding), loading) { pick.launch(arrayOf("video/*")) }
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            var box by remember { mutableStateOf(IntSize.Zero) }
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black).onSizeChanged { box = it },
                contentAlignment = Alignment.Center,
            ) {
                AndroidView(factory = { ctx -> PlayerView(ctx).apply { useController = false; this.player = player } }, modifier = Modifier.fillMaxSize())
                settings?.let { st ->
                    SubtitleText(
                        SubtitleLookup.at(shown, position)?.source?.trim().orEmpty(),
                        st.subtitleStyle,
                        box.width,
                        box.height,
                        Modifier.fillMaxSize(),
                    )
                }
                if (loading) CircularProgressIndicator()
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (missing.isNotEmpty()) {
                    item {
                        Card(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        ) {
                            Text(
                                "찾을 수 없는 동영상이 있어요: ${missing.joinToString(", ")}. 지웠거나 옮겼으면 그 조각은 재생·저장되지 않아요. 휴지통으로 빼고 ＋로 다시 넣어 주세요.",
                                Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
                item {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { if (player.isPlaying) player.pause() else player.play() }) {
                                Icon(if (playing) AppIcons.Pause else Icons.Filled.PlayArrow, contentDescription = if (playing) "멈춤" else "재생")
                            }
                            Text("${ToolText.clock(position)} / ${ToolText.clock(total)}", style = MaterialTheme.typography.bodyMedium)
                            Box(Modifier.weight(1f))
                            TextButton(onClick = { seek(position - 100) }) { Text("−0.1초") }
                            TextButton(onClick = { seek(position + 100) }) { Text("+0.1초") }
                        }
                        Slider(
                            value = position.coerceIn(0, total.coerceAtLeast(1)).toFloat(),
                            onValueChange = { seek(it.toLong()) },
                            valueRange = 0f..total.coerceAtLeast(1).toFloat(),
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { vm.split(position) }) {
                                Icon(AppIcons.Cut, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(" 여기서 나누기")
                            }
                            OutlinedButton(onClick = { vm.markStartAt(position) }) { Text("구간 시작") }
                            OutlinedButton(onClick = { vm.markEndAt(position) }) { Text("구간 끝") }
                            Box {
                                OutlinedButton(onClick = { sortMenu = true }, enabled = clips.size > 1) {
                                    Text("정렬")
                                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                SortMenu(sortMenu, onDismiss = { sortMenu = false }) { by, desc ->
                                    sortMenu = false
                                    if (by == null) vm.reverseOrder() else vm.sort(by, desc)
                                }
                            }
                        }
                        if (markStart != null || markEnd != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "지울 구간: ${markStart?.let(ToolText::clock) ?: "?"} ~ ${markEnd?.let(ToolText::clock) ?: "?"}",
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                TextButton(onClick = vm::clearMarks) { Text("취소") }
                                Button(onClick = vm::deleteMarked, enabled = markStart != null && markEnd != null) { Text("구간 지우기") }
                            }
                        }
                        Text(
                            "나누기: 지금 위치에서 조각을 둘로 · 구간 지우기: 시작·끝을 표시하고 지우기 · 조각마다 ▲▼로 순서, 휴지통으로 빼기",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item {
                    PrimaryTabRow(selectedTabIndex = tab) {
                        Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("조각 ${clips.size}") })
                        Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("자막 ${shown.size}") })
                        Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text(if (look.isDefault) "화질" else "화질 ●") })
                    }
                }
                if (tab == 2) {
                    item {
                        LookPanel(
                            look = look,
                            original = CutOutput.size(sources, clips),
                            result = CutOutput.size(sources, clips, look = look),
                            onChange = vm::setLook,
                        )
                    }
                    item { Box(Modifier.padding(bottom = 16.dp)) }
                    return@LazyColumn
                }
                if (tab == 1) {
                    item {
                        SubtitleTools(
                            status = subtitleStatus,
                            waiting = subtitleJobs.isNotEmpty(),
                            hasLines = shown.isNotEmpty(),
                            onAuto = { if (subtitles.isEmpty()) vm.autoSubtitles() else askAuto = true },
                            onStopWaiting = vm::stopWaitingSubtitles,
                            onAdd = { player.pause(); editing = EditLine(null, position, (position + 2_000).coerceAtMost(total), "") },
                            onSrt = {
                                val first = sources.getOrNull(clips.firstOrNull()?.source ?: -1)?.name ?: "동영상"
                                val rule = settings?.fileNames
                                val video = if (rule != null) SrtFileName.cut(first, null, rule) else SrtFileName.cut(first)
                                saveSrt.launch(video.substringBeforeLast('.') + ".srt")
                            },
                            onClear = vm::clearSubtitles,
                        )
                    }
                    itemsIndexed(placed, key = { i, p -> "s$i:${p.line.startMs}:${p.sub.source}:${p.sub.startMs}" }) { _, p ->
                        val now = position >= p.line.startMs && position < p.line.endMs
                        SubtitleRow(
                            start = p.line.startMs,
                            end = p.line.endMs,
                            text = p.line.text,
                            current = now,
                            onOpen = { seek(p.line.startMs) },
                            onEdit = { player.pause(); editing = EditLine(p.sub, p.line.startMs, p.line.endMs, p.sub.text) },
                        )
                    }
                    item { Box(Modifier.padding(bottom = 16.dp)) }
                    return@LazyColumn
                }
                itemsIndexed(clips, key = { i, c -> "$i:${c.source}:${c.startMs}:${c.endMs}" }) { i, clip ->
                    val current = CutTimeline.locate(clips, position)?.index == i
                    ClipCard(
                        index = i,
                        count = clips.size,
                        clip = clip,
                        source = sources.getOrNull(clip.source),
                        current = current,
                        thumbnail = { vm.thumbnail(clip) },
                        onOpen = { seek(CutTimeline.startOf(clips, i)) },
                        onUp = { vm.move(i, -1) },
                        onDown = { vm.move(i, 1) },
                        onRemove = { vm.remove(i) },
                    )
                }
                item { Box(Modifier.padding(bottom = 16.dp)) }
            }
        }
    }

    if (askAuto) {
        AlertDialog(
            onDismissRequest = { askAuto = false },
            title = { Text("자동 자막을 만들까요?") },
            text = {
                Text(
                    "쓰고 있는 동영상마다 받아쓰기(번역은 설정대로)를 해서 자막을 넣어요. 이미 있는 그 동영상의 자막은 새로 만든 것으로 바뀌어요(되돌리기 가능). " +
                        "같은 동영상으로 다 만든 작업이 첫 화면에 있으면 그것을 바로 가져와요.",
                )
            },
            confirmButton = { TextButton(onClick = { askAuto = false; vm.autoSubtitles() }) { Text("만들기") } },
            dismissButton = { TextButton(onClick = { askAuto = false }) { Text("취소") } },
        )
    }

    editing?.let { e ->
        SubtitleEditDialog(
            line = e,
            total = total,
            position = position,
            onDismiss = { editing = null },
            onDelete = e.sub?.let { sub -> { vm.removeSubtitle(sub); editing = null } },
            onSave = { start, end, text ->
                val ok = if (e.sub == null) vm.addSubtitle(start, end, text) else vm.updateSubtitle(e.sub, start, end, text)
                if (ok) editing = null
            },
        )
    }

    if (askSave) {
        val first = sources.getOrNull(clips.firstOrNull()?.source ?: -1)?.name ?: "동영상"
        val rule = settings?.fileNames
        var burn by remember { mutableStateOf(true) }
        var custom by remember { mutableStateOf("") }
        val customName = custom.trim().takeIf { it.isNotEmpty() }
        AlertDialog(
            onDismissRequest = { askSave = false },
            title = { Text("어떻게 저장할까요?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = custom,
                        onValueChange = { custom = it },
                        label = { Text("파일 이름 (비우면 규칙대로)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (shown.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("자막 입히기", style = MaterialTheme.typography.titleSmall)
                                Text("자막 ${shown.size}줄을 화면에 그려 넣어요(설정의 자막 모양대로).", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = burn, onCheckedChange = { burn = it })
                        }
                    }
                    if (!look.isDefault) {
                        Text("화질 손보기: ${look.summary()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    SaveChoice("하나로 이어서 저장", "조각 ${clips.size}개를 차례로 이어 ${ToolText.length(total)}짜리 한 편으로 · ${customName?.let { SrtFileName.custom(it, null) } ?: if (rule != null) SrtFileName.cut(first, null, rule) else "CUT_…"}") {
                        askSave = false
                        vm.save(CutSave.JOIN, burn && shown.isNotEmpty(), customName)
                    }
                    if (clips.size > 1) {
                        SaveChoice("조각마다 따로 저장", "${clips.size}개 파일 · ${customName?.let { SrtFileName.custom(it, 1) } ?: if (rule != null) SrtFileName.cut(first, 1, rule) else "CUT_…_01"} …") {
                            askSave = false
                            vm.save(CutSave.EACH, burn && shown.isNotEmpty(), customName)
                        }
                    }
                    Text(
                        "갤러리의 Movies/SubtitleApp 폴더에 저장해요. 크기가 다른 동영상은 첫 조각의 크기에 맞추고 남는 곳은 검은 띠로 채워요.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { askSave = false }) { Text("취소") } },
        )
    }
}

/** 화질 탭: 밝기·대비·채도·선명도 막대와 크기 키우기. 결과 전체에 적용된다. */
@Composable
private fun LookPanel(look: CutLook, original: Pair<Int, Int>, result: Pair<Int, Int>, onChange: (CutLook) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LookSlider("밝기", look.brightness, -100f..100f) { onChange(look.copy(brightness = it)) }
        LookSlider("대비", look.contrast, -100f..100f) { onChange(look.copy(contrast = it)) }
        LookSlider("채도", look.saturation, -100f..100f) { onChange(look.copy(saturation = it)) }
        LookSlider("선명도", look.sharpness, 0f..100f) { onChange(look.copy(sharpness = it)) }
        Text("크기 키우기 (업스케일)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf<Int?>(null, 1080, 1440, 2160).forEach { t ->
                FilterChip(
                    selected = look.upscale == t,
                    onClick = { onChange(look.copy(upscale = t)) },
                    label = { Text(when (t) { null -> "원래 크기"; 2160 -> "4K"; else -> "${t}p" }) },
                )
            }
        }
        Text(
            if (result == original) "결과 크기 ${original.first}×${original.second}" + if (look.upscale != null) " (이미 이 크기 이상이라 그대로 둬요)" else ""
            else "결과 크기 ${original.first}×${original.second} → ${result.first}×${result.second}",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "밝기·대비·채도·선명도는 위 미리보기에 바로 보이고, 크기 키우기는 저장할 때 적용돼요. 손본 화질은 결과 동영상 전체에 들어가요. " +
                "4K는 휴대폰에 따라 만들지 못할 수 있고, 그때는 720p 이하로 다시 만들어요.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = { onChange(CutLook()) }, enabled = !look.isDefault) { Text("처음 값으로") }
    }
}

@Composable
private fun LookSlider(label: String, value: Int, range: ClosedFloatingPointRange<Float>, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(52.dp))
        Slider(value = value.toFloat(), onValueChange = { onChange(Math.round(it)) }, valueRange = range, modifier = Modifier.weight(1f))
        Text(if (value > 0 && range.start < 0f) "+$value" else "$value", style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(44.dp).padding(start = 8.dp))
        TextButton(onClick = { onChange(0) }, enabled = value != 0) { Text("0") }
    }
}

private data class EditLine(val sub: CutSubtitle?, val startMs: Long, val endMs: Long, val text: String)

private fun mediaItem(sources: List<CutSource>, c: CutClip): MediaItem = MediaItem.Builder()
    .setUri(Uri.parse(sources[c.source].uri))
    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.startMs).setEndPositionMs(c.endMs).build())
    .build()

@Composable
private fun Empty(modifier: Modifier, loading: Boolean, onPick: () -> Unit) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(AppIcons.Cut, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text("동영상을 골라 자르고 이어 붙여요", style = MaterialTheme.typography.titleMedium)
        Text(
            "여러 개를 고르면 고른 순서대로 이어져요. 필요 없는 부분을 지우고, 나누고, 순서를 바꾼 뒤 한 편으로 또는 조각마다 저장해요. 원본은 그대로 둬요. 편집 내용은 저절로 저장돼서 나중에 이어서 고칠 수 있어요.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (loading) CircularProgressIndicator() else Button(onClick = onPick) { Text("동영상 고르기 (여러 개 가능)") }
    }
}

@Composable
private fun SaveChoice(title: String, detail: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ClipCard(
    index: Int,
    count: Int,
    clip: CutClip,
    source: CutSource?,
    current: Boolean,
    thumbnail: suspend () -> Bitmap?,
    onOpen: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val image by produceState<Bitmap?>(null, clip) { value = thumbnail() }
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable(onClick = onOpen),
        colors = if (current) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors(),
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 80.dp, height = 45.dp).background(Color.Black), contentAlignment = Alignment.Center) {
                image?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text("조각 ${index + 1} · ${ToolText.length(clip.lengthMs)}", style = MaterialTheme.typography.titleSmall)
                Text(
                    "${source?.name ?: "?"} · ${ToolText.clock(clip.startMs)}~${ToolText.clock(clip.endMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onUp, enabled = index > 0) { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "앞으로") }
            IconButton(onClick = onDown, enabled = index < count - 1) { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "뒤로") }
            IconButton(onClick = onRemove) { Icon(Icons.Filled.Delete, contentDescription = "조각 빼기") }
        }
    }
}

/** 정렬 메뉴. 고른 것을 (기준, 거꾸로)로 알려 준다. 기준이 null이면 "지금 순서 거꾸로". */
@Composable
private fun SortMenu(open: Boolean, onDismiss: () -> Unit, onPick: (CutSort?, Boolean) -> Unit) {
    DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
        val items = listOf(
            Triple(CutSort.NAME, false, "파일 이름 (1→9, 가→하)"),
            Triple(CutSort.NAME, true, "파일 이름 거꾸로 (9→1)"),
            Triple(CutSort.TAKEN, false, "찍은·만든 날짜 (오래된 것부터)"),
            Triple(CutSort.TAKEN, true, "찍은·만든 날짜 (최근 것부터)"),
            Triple(CutSort.MODIFIED, false, "수정한 날짜 (오래된 것부터)"),
            Triple(CutSort.MODIFIED, true, "수정한 날짜 (최근 것부터)"),
            Triple(CutSort.SIZE, false, "크기 (작은 것부터)"),
            Triple(CutSort.SIZE, true, "크기 (큰 것부터)"),
            Triple(CutSort.LENGTH, false, "길이 (짧은 조각부터)"),
            Triple(CutSort.LENGTH, true, "길이 (긴 조각부터)"),
            Triple(CutSort.PICKED, false, "고른 순서"),
            Triple(CutSort.PICKED, true, "고른 순서 거꾸로"),
        )
        items.forEachIndexed { i, (by, desc, label) ->
            if (i > 0 && !desc) HorizontalDivider()
            DropdownMenuItem(text = { Text(label) }, onClick = { onPick(by, desc) })
        }
        HorizontalDivider()
        DropdownMenuItem(text = { Text("지금 순서 거꾸로") }, onClick = { onPick(null, false) })
        Text(
            "같은 동영상에서 나눈 조각은 시간 순서대로 붙어 있어요(길이 정렬만 조각마다). 되돌리기로 되돌릴 수 있어요.",
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 260.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SubtitleTools(
    status: String?,
    waiting: Boolean,
    hasLines: Boolean,
    onAuto: () -> Unit,
    onStopWaiting: () -> Unit,
    onAdd: () -> Unit,
    onSrt: () -> Unit,
    onClear: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onAuto, enabled = !waiting) { Text("자동 자막 만들기") }
            OutlinedButton(onClick = onAdd) { Text("＋ 여기에 자막") }
            OutlinedButton(onClick = onSrt, enabled = hasLines) { Text("SRT로 저장") }
            if (hasLines) TextButton(onClick = onClear) { Text("모두 지우기") }
        }
        if (waiting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text("  " + (status ?: "자막 만드는 중…"), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onStopWaiting) { Text("그만 기다리기") }
            }
        }
        Text(
            if (hasLines) "줄을 누르면 그 자리로 가요 · 연필로 글·시간 고치기 · 자막은 대사와 함께 다녀서 조각을 자르거나 옮겨도 맞아요"
            else "자동 자막: 동영상마다 받아쓰기(번역은 설정대로) · ＋: 지금 위치에 2초짜리 줄 넣기",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SubtitleRow(start: Long, end: Long, text: String, current: Boolean, onOpen: () -> Unit, onEdit: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable(onClick = onOpen),
        colors = if (current) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors(),
    ) {
        Row(Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${ToolText.clock(start)} → ${ToolText.clock(end)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, contentDescription = "자막 고치기") }
        }
    }
}

/** 자막 한 줄 고치기·넣기: 글, 시작·끝(지금 위치로 / ±0.1초). */
@Composable
private fun SubtitleEditDialog(
    line: EditLine,
    total: Long,
    position: Long,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)?,
    onSave: (Long, Long, String) -> Unit,
) {
    var text by remember(line) { mutableStateOf(line.text) }
    var start by remember(line) { mutableLongStateOf(line.startMs) }
    var end by remember(line) { mutableLongStateOf(line.endMs) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (line.sub == null) "자막 넣기" else "자막 고치기") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("자막") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                TimeRow("시작", start, onSet = { start = it.coerceIn(0, total) }, now = position)
                TimeRow("끝", end, onSet = { end = it.coerceIn(0, total) }, now = position)
                if (end <= start) Text("끝이 시작보다 뒤여야 해요.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Text(
                    "한 줄은 한 조각 안에 들어가요(조각 경계를 넘으면 그 조각 끝에서 잘려요). 글을 비우고 저장하면 지워져요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(start, end, text) }, enabled = end > start && (line.sub != null || text.isNotBlank())) { Text("저장") } },
        dismissButton = {
            Row {
                onDelete?.let { TextButton(onClick = it) { Text("지우기", color = MaterialTheme.colorScheme.error) } }
                TextButton(onClick = onDismiss) { Text("취소") }
            }
        },
    )
}

@Composable
private fun TimeRow(label: String, ms: Long, onSet: (Long) -> Unit, now: Long) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label ${ToolText.clock(ms)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { onSet(ms - 100) }) { Text("−0.1") }
        TextButton(onClick = { onSet(ms + 100) }) { Text("+0.1") }
        TextButton(onClick = { onSet(now) }) { Text("지금") }
    }
}
