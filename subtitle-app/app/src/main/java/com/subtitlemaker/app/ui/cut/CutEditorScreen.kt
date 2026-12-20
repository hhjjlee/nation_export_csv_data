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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import com.subtitlemaker.app.cut.CutSave
import com.subtitlemaker.app.cut.CutScheduler
import com.subtitlemaker.app.cut.CutSource
import com.subtitlemaker.app.cut.CutTimeline
import com.subtitlemaker.app.export.SrtFileName
import com.subtitlemaker.app.ui.AppIcons
import com.subtitlemaker.app.ui.ToolText
import kotlinx.coroutines.delay

/** 첫 화면의 "동영상 편집": 여러 동영상을 골라 자르고(구간 지우기·나누기), 순서를 바꾸고, 이어서 저장한다. */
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
    val snackbar = remember { SnackbarHostState() }
    var askSave by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> vm.add(uris) }

    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(player) { onDispose { player.release() } }
    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    val total = CutTimeline.total(clips)

    // 조각이 바뀌면 재생 목록을 다시 만들고, 보던 자리(결과 동영상 위의 시각)로 돌아간다.
    LaunchedEffect(clips, sources) {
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
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black), contentAlignment = Alignment.Center) {
                AndroidView(factory = { ctx -> PlayerView(ctx).apply { useController = false; this.player = player } }, modifier = Modifier.fillMaxSize())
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

    if (askSave) {
        val first = sources.getOrNull(clips.firstOrNull()?.source ?: -1)?.name ?: "동영상"
        val rule = context.app.settings.settings.collectAsStateWithLifecycle(initialValue = null).value?.fileNames
        AlertDialog(
            onDismissRequest = { askSave = false },
            title = { Text("어떻게 저장할까요?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SaveChoice("하나로 이어서 저장", "조각 ${clips.size}개를 차례로 이어 ${ToolText.length(total)}짜리 한 편으로 · ${if (rule != null) SrtFileName.cut(first, null, rule) else "CUT_…"}") {
                        askSave = false
                        vm.save(CutSave.JOIN)
                    }
                    if (clips.size > 1) {
                        SaveChoice("조각마다 따로 저장", "${clips.size}개 파일 · ${if (rule != null) SrtFileName.cut(first, 1, rule) else "CUT_…_01"} …") {
                            askSave = false
                            vm.save(CutSave.EACH)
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
