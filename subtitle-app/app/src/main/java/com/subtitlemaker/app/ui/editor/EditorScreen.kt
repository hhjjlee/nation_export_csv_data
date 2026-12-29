@file:OptIn(UnstableApi::class, ExperimentalMaterial3Api::class)

package com.subtitlemaker.app.ui.editor

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.subtitlemaker.app.ui.player.FullscreenPlayer
import com.subtitlemaker.app.ui.player.PlayerTools
import com.subtitlemaker.app.ui.player.VideoPlayerBox
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import com.subtitlemaker.app.capture.GifOptions
import com.subtitlemaker.app.edit.VideoEdit
import com.subtitlemaker.app.gif.GifPlan
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import com.subtitlemaker.app.app
import com.subtitlemaker.app.audio.AudioNotice
import com.subtitlemaker.app.export.SrtFileName
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleLookup
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.TimeText
import com.subtitlemaker.app.model.displayText
import com.subtitlemaker.app.ui.AppIcons
import com.subtitlemaker.app.ui.SUBTITLE_MODES
import kotlinx.coroutines.delay

private val SHIFTS = listOf(-500L to "−0.5초", -100L to "−0.1초", 100L to "+0.1초", 500L to "+0.5초")

private val EditSaver = Saver<VideoEdit, String>(save = { it.encode() }, restore = { VideoEdit.decode(it) })

private val GifSaver = listSaver<GifOptions, Long>(
    save = { listOf(it.startMs, it.endMs, it.width.toLong(), it.fps.toLong(), if (it.dither) 1 else 0, if (it.subtitles) 1 else 0) },
    restore = { GifOptions(it[0], it[1], it[2].toInt(), it[3].toInt(), it[4] == 1L, it[5] == 1L) },
)

/** 완성된 자막을 영상과 함께 보며 고치고, SRT나 자막 입힌 동영상으로 내보낸다. */
@Composable
fun EditorScreen(jobId: Long, startMs: Long?, onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: EditorViewModel = viewModel(key = "editor-$jobId") { EditorViewModel(context.app, jobId) }
    val job by vm.job.collectAsStateWithLifecycle()
    val segments by vm.segments.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val audioReport by vm.audioReport.collectAsStateWithLifecycle()
    val modeOverride by vm.mode.collectAsStateWithLifecycle()
    val burnState by vm.burnState.collectAsStateWithLifecycle()
    val syncProgress by vm.syncProgress.collectAsStateWithLifecycle()
    val canUndoSync by vm.canUndoSync.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val playable by vm.playable.collectAsStateWithLifecycle()
    val costText by vm.costText.collectAsStateWithLifecycle()
    val j = job
    if (j == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val mode = modeOverride ?: settings.defaultMode
    val sorted = remember(segments) { segments.sortedBy { it.startMs } }

    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(player) { onDispose { player.release() } }
    // 재생용 MP4가 다 만들어지면 그것으로 다시 연다.
    val source = remember(j.videoPath, j.sourceUri, playable?.ready) { vm.source(j) }
    val videoUri = source.uri
    var startHandled by rememberSaveable { mutableStateOf(false) }
    var confirmOriginal by remember { mutableStateOf(false) }
    com.subtitlemaker.app.ui.OriginalDeleteEffects(vm.deleteFlow)
    if (confirmOriginal) {
        AlertDialog(
            onDismissRequest = { confirmOriginal = false },
            title = { Text("원본 동영상 지우기") },
            text = { Text("자막 입힌 동영상이 갤러리에 있을 때만 원본을 지워요. 안드로이드가 확인 창을 띄워요. 지운 뒤에는 자막 입힌 동영상(또는 앱 안 사본)으로 볼 수 있어요.") },
            confirmButton = { TextButton(onClick = { confirmOriginal = false; player.pause(); vm.deleteOriginal() }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { confirmOriginal = false }) { Text("취소") } },
        )
    }
    LaunchedEffect(videoUri) {
        player.setMediaItem(MediaItem.fromUri(videoUri))
        // 미리보기 장면에서 열었으면 그 자리부터(처음 한 번만).
        if (startMs != null && !startHandled) {
            player.seekTo(startMs)
            startHandled = true
        }
        player.prepare()
    }
    LifecycleStartEffect(player) { onStopOrDispose { player.pause() } }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var videoAspect by remember { mutableFloatStateOf(16f / 9f) }
    // 화면에 보이는 방향의 영상 크기(편집 결과 크기·GIF 크기 계산에 쓴다). 모르면 0.
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    videoAspect = size.width * size.pixelWidthHeightRatio / size.height
                    videoWidth = (size.width * size.pixelWidthHeightRatio).roundToInt()
                    videoHeight = size.height
                }
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val thumbs = context.app.thumbnails
    val seekPreview: suspend (Long) -> ImageBitmap? = remember(videoUri) { { ms -> thumbs.frameAt(videoUri.toString(), ms) } }
    var positionMs by remember { mutableLongStateOf(0L) }
    var videoDurationMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition
            if (player.duration > 0) videoDurationMs = player.duration
            delay(100)
        }
    }
    // 꺼낸 소리가 영상보다 많이 짧으면(일부 손상된 동영상) 조용히 끝내지 않고 알려 준다. 플레이어가 길이를 못 읽는
    // 동영상(목차 없는 TS 등)은 소리를 꺼낼 때 잰 길이로 판단하고, 무엇이 문제였는지 추출 기록도 함께 보여 준다.
    val audioNotice = remember(j.durationMs, videoDurationMs, audioReport) { AudioNotice.of(j.durationMs, videoDurationMs, audioReport) }
    var noticeOpen by remember { mutableStateOf(false) }
    val current = SubtitleLookup.at(sorted, positionMs)

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        val m = message ?: return@LaunchedEffect
        vm.message.value = null
        snackbar.showSnackbar(m)
    }
    val saveSrt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        if (uri != null) vm.saveSrt(uri, mode)
    }
    var menuOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Segment?>(null) }
    var deleting by remember { mutableStateOf<Segment?>(null) }
    var confirmRestart by remember { mutableStateOf(false) }
    var confirmAutoSync by remember { mutableStateOf(false) }

    /** 재생 위치에 맞추려는 줄과, 단추를 누른 순간의 재생 위치. */
    var anchoring by remember { mutableStateOf<Pair<Segment, Long>?>(null) }

    // ---- 캡처·GIF·편집 ----
    var panel by rememberSaveable { mutableStateOf(ToolPanel.NONE) }
    BackHandler(enabled = panel != ToolPanel.NONE) { panel = ToolPanel.NONE }
    val notice by vm.tools.notice.collectAsStateWithLifecycle()
    val gifProgress by vm.tools.gifProgress.collectAsStateWithLifecycle()
    var gifOptions by rememberSaveable(stateSaver = GifSaver) { mutableStateOf(GifOptions(0, GifPlan.DEFAULT_MS)) }
    var gifOpened by rememberSaveable { mutableStateOf(false) }
    var edit by rememberSaveable(stateSaver = EditSaver) { mutableStateOf(VideoEdit()) }
    var editOpened by rememberSaveable { mutableStateOf(false) }
    // 넣을 자막이 있는지: 자막이 없거나, 보는 영상이 자막 입힌 영상(원본을 지운 경우)이면 넣지 않는다.
    val subtitlesAvailable = sorted.isNotEmpty() && !source.subtitlesBaked
    fun openGif() {
        player.pause()
        fullscreen = false
        // 구간은 열 때마다 지금 장면에 맞추고, 크기·장 수·색은 지난번 고른 대로 둔다.
        val (start, end) = GifPlan.defaultRange(SubtitleLookup.at(sorted, player.currentPosition), player.currentPosition, videoDurationMs)
        gifOptions = gifOptions.copy(startMs = start, endMs = end, subtitles = if (gifOpened) gifOptions.subtitles else settings.toolSubtitles)
        gifOpened = true
        panel = ToolPanel.GIF
    }
    fun openEdit() {
        player.pause()
        fullscreen = false
        if (!editOpened) edit = edit.copy(subtitles = settings.toolSubtitles)
        editOpened = true
        panel = ToolPanel.EDIT
    }
    val tools = PlayerTools(
        subtitlesDefault = settings.toolSubtitles,
        subtitlesAvailable = subtitlesAvailable,
        notice = notice,
        onCapture = { withSubtitle, screen ->
            vm.tools.capture(videoUri, j.displayName, player.currentPosition, withSubtitle && subtitlesAvailable, mode, subtitlesAvailable, screen)
        },
        onGif = ::openGif,
        onEdit = ::openEdit,
    )
    // "구간 미리 보기": 구간의 시작부터 재생하고 끝에서 멈춘다(그 전에 멈추거나 다른 곳으로 옮기면 그만둔다).
    var previewEnd by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(previewEnd) {
        val end = previewEnd ?: return@LaunchedEffect
        while (player.playWhenReady && player.currentPosition < end) delay(40)
        if (player.currentPosition >= end) player.pause()
        previewEnd = null
    }
    fun previewRange(start: Long, end: Long) {
        player.seekTo(start)
        player.play()
        previewEnd = end
    }
    // 편집 미리보기 장면: 편집 화면이 열려 있는 동안 재생 위치가 바뀌면 다시 읽는다.
    var editFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(panel == ToolPanel.EDIT, videoUri) {
        if (panel != ToolPanel.EDIT) return@LaunchedEffect
        var shownAt = Long.MIN_VALUE
        while (true) {
            val at = player.currentPosition
            if (kotlin.math.abs(at - shownAt) > 400) {
                thumbs.frameAt(videoUri.toString(), at, 480)?.let { editFrame = it }
                shownAt = at
            }
            delay(800)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(j.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") } },
                actions = {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "내보내기") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text("SRT 저장") }, onClick = {
                            menuOpen = false
                            saveSrt.launch(SrtFileName.of(j.displayName, mode, settings.fileNames))
                        })
                        DropdownMenuItem(text = { Text("찾아 바꾸기 규칙 적용") }, onClick = {
                            menuOpen = false
                            vm.applyReplaceRules()
                        })
                        DropdownMenuItem(text = { Text("자막 입힌 동영상 만들기") }, onClick = {
                            menuOpen = false
                            player.pause()
                            vm.burnIn(mode)
                        })
                        DropdownMenuItem(text = { Text("전용 플레이어로 보기") }, onClick = {
                            menuOpen = false
                            player.pause()
                            com.subtitlemaker.app.play.PlaySession.open(listOf(com.subtitlemaker.app.play.PlayItem(videoUri, j.displayName, j.id)), 0, player.currentPosition)
                        })
                        DropdownMenuItem(text = { Text("GIF 만들기") }, onClick = {
                            menuOpen = false
                            openGif()
                        })
                        DropdownMenuItem(text = { Text("동영상 편집") }, onClick = {
                            menuOpen = false
                            openEdit()
                        })
                        DropdownMenuItem(text = { Text("원본 동영상 지우기") }, onClick = {
                            menuOpen = false
                            confirmOriginal = true
                        })
                        DropdownMenuItem(text = { Text("자막 처음부터 다시 만들기") }, onClick = {
                            menuOpen = false
                            confirmRestart = true
                        })
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            // 영상 비율대로, 화면 높이의 55%까지. 전체화면 동안에는 같은 자리를 검게 비워 둔다.
            Box(
                Modifier.fillMaxWidth().heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.55f).dp).background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                val boxModifier = Modifier.aspectRatio(videoAspect)
                if (fullscreen) {
                    Box(boxModifier)
                } else {
                    VideoPlayerBox(
                        player = player,
                        segments = sorted,
                        mode = mode,
                        style = settings.subtitleStyle,
                        fullscreen = false,
                        onToggleFullscreen = { fullscreen = true },
                        seekPreview = seekPreview,
                        modifier = boxModifier,
                        tools = tools,
                    )
                }
            }
            if (fullscreen) {
                FullscreenPlayer(
                    player = player,
                    segments = sorted,
                    mode = mode,
                    style = settings.subtitleStyle,
                    landscape = videoAspect > 1f,
                    seekPreview = seekPreview,
                    onDismiss = { fullscreen = false },
                    tools = tools,
                )
            }
            when (panel) {
                ToolPanel.GIF -> GifPanel(
                    options = gifOptions,
                    onOptions = { gifOptions = it },
                    positionMs = positionMs,
                    durationMs = videoDurationMs,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight,
                    subtitlesAvailable = subtitlesAvailable,
                    progress = gifProgress,
                    onSeek = { player.seekTo(it) },
                    onPreview = { previewRange(gifOptions.startMs, gifOptions.endMs) },
                    onMake = {
                        player.pause()
                        vm.tools.makeGif(videoUri, j.displayName, gifOptions.copy(subtitles = gifOptions.subtitles && subtitlesAvailable), mode, subtitlesAvailable)
                    },
                    onCancel = vm.tools::cancelGif,
                    onClose = { panel = ToolPanel.NONE },
                )
                ToolPanel.EDIT -> EditPanel(
                    edit = edit,
                    onEdit = { edit = it },
                    positionMs = positionMs,
                    durationMs = videoDurationMs,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight,
                    frame = editFrame,
                    subtitlesAvailable = subtitlesAvailable,
                    busy = burnState != null,
                    onSeek = { player.seekTo(it) },
                    onPreview = { previewRange(edit.startMs, edit.endMs ?: videoDurationMs) },
                    onMake = {
                        player.pause()
                        val chosen = (if (subtitlesAvailable) edit else edit.copy(subtitles = false)).normalized(videoDurationMs, videoWidth, videoHeight)
                        vm.makeEdit(chosen, mode, subtitlesAvailable)
                        panel = ToolPanel.NONE
                    },
                    onClose = { panel = ToolPanel.NONE },
                )
                ToolPanel.NONE ->
                // 영상만 위에 고정하고, 안내 카드·자막 모드·싱크 단추는 자막 목록과 함께 올라가게 해 목록 자리를 넓힌다.
                LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "header") {
                        Column {
                        playable?.takeIf { !it.ready }?.let { p ->
                            Card(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        "이 동영상 형식(WMV 등)은 앱 안에서 바로 재생할 수 없어 재생용 MP4로 바꿔요. 다 되면 미리보기·캡처·자막 입히기가 돼요.",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    when {
                                        p.progress != null -> LinearProgressIndicator(progress = { p.progress }, modifier = Modifier.fillMaxWidth())
                                        p.queued -> Text("차례를 기다리는 중…", style = MaterialTheme.typography.bodySmall)
                                        else -> TextButton(onClick = vm::makePlayable) { Text("재생용 MP4 만들기") }
                                    }
                                }
                            }
                        }
                        Text(
                            costText,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                        burnState?.let { state ->
                            // 백그라운드에서 만드는 중: 화면을 막지 않고 위에 상태만 보여 준다.
                            Card(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(state.text(), style = MaterialTheme.typography.bodyMedium)
                                    if (state.running) {
                                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                                    } else {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    }
                                    Text(
                                        "다른 화면으로 가거나 앱을 나가도 계속 만들어요. 다 되면 알림으로 알려 드려요.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    TextButton(onClick = vm::cancelBurnIn) { Text("만들기 취소") }
                                }
                            }
                        }
                        gifProgress?.let { progress ->
                        Card(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("GIF 만드는 중 · ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                Row {
                                    TextButton(onClick = { panel = ToolPanel.GIF }) { Text("GIF 화면 열기") }
                                    TextButton(onClick = vm.tools::cancelGif) { Text("그만두기") }
                                }
                            }
                        }
                    }
                    syncProgress?.let { progress ->
                            Card(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(progress.text, style = MaterialTheme.typography.bodyMedium)
                                    val fraction = progress.fraction
                                    if (fraction != null) {
                                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                                    } else {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    }
                                    Text(
                                        "이 화면을 열어 둔 채 기다려 주세요. 끝날 때까지 자막은 바뀌지 않아요.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    TextButton(onClick = vm::cancelAutoSync) { Text("그만두기") }
                                }
                            }
                        }
                        audioNotice?.let { notice ->
                            val warn = notice.warning != null
                            Card(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (warn) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                                ),
                            ) {
                                val onColor = if (warn) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(notice.warning ?: "소리 추출 정보", style = MaterialTheme.typography.bodySmall, color = onColor)
                                    if (notice.details.isNotEmpty()) {
                                        if (noticeOpen) {
                                            notice.details.forEach { d -> Text("• $d", style = MaterialTheme.typography.bodySmall, color = onColor) }
                                        }
                                        TextButton(onClick = { noticeOpen = !noticeOpen }) { Text(if (noticeOpen) "접기" else "원인 보기") }
                                    }
                                    // 파일이 덜 받아졌으면 다시 만들어도 같으므로 단추를 보여 주지 않는다.
                                    if (warn && !notice.incompleteFile) TextButton(onClick = { player.pause(); confirmRestart = true }) { Text("자막 처음부터 다시 만들기") }
                                }
                            }
                        }
                        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SUBTITLE_MODES.forEach { (m, label) ->
                                FilterChip(selected = mode == m, onClick = { vm.mode.value = m }, label = { Text(label) })
                            }
                        }
                        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("싱크 전체 이동", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                            if (canUndoSync) TextButton(onClick = vm::undoSync, enabled = syncProgress == null) { Text("되돌리기") }
                            TextButton(onClick = { confirmAutoSync = true }, enabled = syncProgress == null && sorted.isNotEmpty()) { Text("자동으로 맞추기") }
                        }
                        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SHIFTS.forEach { (delta, label) ->
                                OutlinedButton(onClick = { vm.shift(delta) }, enabled = syncProgress == null, modifier = Modifier.weight(1f)) { Text(label, maxLines = 1) }
                            }
                        }
                        HorizontalDivider(Modifier.padding(top = 8.dp))
                        }
                    }
                    items(sorted, key = { it.index }) { seg ->
                        SegmentRow(
                            seg = seg,
                            active = seg.index == current?.index,
                            onSeek = { player.seekTo(seg.startMs) },
                            onAnchor = {
                                // 누른 순간의 위치를 잡아 둔다(묻는 동안 영상이 흘러가지 않게 멈춘다).
                                val position = player.currentPosition
                                player.pause()
                                anchoring = seg to position
                            },
                            onEdit = { editing = seg },
                            onDelete = { deleting = seg },
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    editing?.let { seg ->
        SegmentEditDialog(seg, onDismiss = { editing = null }) { start, end, source, korean ->
            vm.update(seg.index, start, end, source, korean)
            editing = null
        }
    }
    deleting?.let { seg ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("이 줄을 지울까요?") },
            text = { Text(seg.korean ?: seg.source) },
            confirmButton = { TextButton(onClick = { vm.delete(seg.index); deleting = null }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("취소") } },
        )
    }
    anchoring?.let { (seg, position) ->
        AnchorDialog(seg, position, onDismiss = { anchoring = null }) { scope ->
            vm.anchor(seg.index, position, scope)
            anchoring = null
        }
    }
    if (confirmAutoSync) {
        AlertDialog(
            onDismissRequest = { confirmAutoSync = false },
            title = { Text("싱크를 자동으로 맞출까요?") },
            text = {
                Text(
                    "영상에서 말소리가 시작되는 곳을 찾아 자막 시간을 고쳐요. 폰 안에서만 하니 API 비용이 들지 않고, " +
                        "‘되돌리기’로 언제든 되돌릴 수 있어요.\n\n배경음악이나 효과음이 큰 영상은 잘 맞지 않을 수 있어요. " +
                        "그럴 때는 대사가 시작될 때 그 줄의 ◎ 단추를 눌러 직접 맞춰 보세요.",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAutoSync = false
                    vm.autoSync()
                }) { Text("맞추기") }
            },
            dismissButton = { TextButton(onClick = { confirmAutoSync = false }) { Text("취소") } },
        )
    }
    if (confirmRestart) {
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            title = { Text("자막을 처음부터 다시 만들까요?") },
            text = { Text("지금 자막과 고친 내용은 지워지고, 소리 추출부터 다시 해요. 자막이 일부만 만들어졌을 때 쓰세요.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestart = false
                    player.pause()
                    vm.restart()
                }) { Text("다시 만들기") }
            },
            dismissButton = { TextButton(onClick = { confirmRestart = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun SegmentRow(seg: Segment, active: Boolean, onSeek: () -> Unit, onAnchor: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val bg = if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    Row(
        Modifier.fillMaxWidth().background(bg).clickable(onClick = onSeek).padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("${TimeText.format(seg.startMs)} → ${TimeText.format(seg.endMs)}", style = MaterialTheme.typography.labelSmall)
            Text(seg.source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val korean = seg.korean
            if (korean != null) {
                Text(korean, style = MaterialTheme.typography.bodyLarge)
            } else {
                Text("번역 없음", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        // 단추가 셋이라 조금 작게 그린다(글이 들어갈 자리를 남긴다).
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
            RowAction(AppIcons.Target, "지금 재생 위치에 맞추기", onAnchor)
            RowAction(Icons.Filled.Edit, "고치기", onEdit)
            RowAction(Icons.Filled.Delete, "지우기", onDelete)
        }
    }
}

@Composable
private fun RowAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) { Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp)) }
}
