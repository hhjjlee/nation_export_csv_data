package com.subtitlemaker.app.ui.play

import android.app.PictureInPictureParams
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.subtitlemaker.app.app
import com.subtitlemaker.app.cut.CutLook
import com.subtitlemaker.app.cut.CutProject
import com.subtitlemaker.app.cut.CutSource
import com.subtitlemaker.app.cut.CutTimeline
import com.subtitlemaker.app.cut.LookEffects
import com.subtitlemaker.app.convert.SubtitleFiles
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleLookup
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.TapSeek
import com.subtitlemaker.app.model.displayText
import com.subtitlemaker.app.pipeline.labelKo
import com.subtitlemaker.app.play.AbRepeat
import com.subtitlemaker.app.play.LevelSwipe
import com.subtitlemaker.app.play.PlayPrefs
import com.subtitlemaker.app.play.PlayRequest
import com.subtitlemaker.app.play.PlaySession
import com.subtitlemaker.app.play.ResumePlan
import com.subtitlemaker.app.play.SubtitleMatch
import com.subtitlemaker.app.play.SubtitleShift
import com.subtitlemaker.app.play.SwipeSeek
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.share.JobStarter
import com.subtitlemaker.app.share.UriAccess
import com.subtitlemaker.app.ui.player.CenterButtons
import com.subtitlemaker.app.ui.player.JUMP_MS
import com.subtitlemaker.app.ui.player.SubtitleText
import com.subtitlemaker.app.ui.player.findActivity
import com.subtitlemaker.app.ui.player.nextSpeed
import com.subtitlemaker.app.ui.player.playerClock
import com.subtitlemaker.app.ui.player.speedLabel
import com.subtitlemaker.app.ui.tools.decodeSubtitleBytes
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class PlayPanel { NONE, SUBS, SYNC, LOOK, QUEUE }

/**
 * 전용 플레이어. 화면 전체로 틀고, 이 앱이 만든 자막을 바로 얹는다.
 * 손짓: 한 번 탭 = 단추 보이기/숨기기, 두 번 탭 = 왼쪽·오른쪽 10초 이동(가운데는 재생/멈춤),
 * 좌우로 밀기 = 이동, 왼쪽 위아래 = 화면 밝기, 오른쪽 위아래 = 음량, 길게 누르기 = 2배속, 두 손가락 = 확대.
 */
@Composable
fun PlayScreen(onBack: () -> Unit, onOpenJob: (Long, Long) -> Unit, onOpenCut: (Long) -> Unit) {
    val request by PlaySession.request.collectAsStateWithLifecycle()
    val req = request
    if (req == null || req.items.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    // 다른 목록을 받으면(다른 앱에서 또 보냄) 재생기와 상태를 모두 새로 만든다.
    MaterialTheme(colorScheme = darkColorScheme()) { key(req) { PlayContent(req, onBack, onOpenJob, onOpenCut) } }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PlayContent(req: PlayRequest, onBack: () -> Unit, onOpenJob: (Long, Long) -> Unit, onOpenCut: (Long) -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val activity = remember(context) { context.findActivity() }
    val scope = rememberCoroutineScope()
    val prefs = remember { PlayPrefs(context) }
    val white = Color.White

    var index by rememberSaveable { mutableIntStateOf(req.index) }
    val item = req.items[index.coerceIn(req.items.indices)]
    val key = item.uri.toString()
    val latestReq by rememberUpdatedState(req)

    // ---- 자막: 이 동영상으로 만든 자막 작업, 또는 직접 불러온 자막 파일 ----
    val settings by app.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val jobs by app.store.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val job = remember(item, jobs) { item.jobId?.let { id -> jobs.firstOrNull { it.id == id } } ?: SubtitleMatch.find(key, item.name, jobs) }
    val jobId = job?.id
    val segmentFlow = remember(jobId) { if (jobId != null) app.store.observeSegments(jobId) else flowOf(emptyList()) }
    val jobSegments by segmentFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    var fileSegments by remember { mutableStateOf<List<Segment>?>(null) }
    val segments = remember(jobSegments, fileSegments, jobId) { (fileSegments ?: if (jobId != null) jobSegments else emptyList()).sortedBy { it.startMs } }
    val latestSegments by rememberUpdatedState(segments)
    var modeOverride by remember { mutableStateOf<SubtitleMode?>(null) }
    var subsOn by remember { mutableStateOf(true) }
    val mode = modeOverride ?: settings.defaultMode
    var offsetMs by remember { mutableLongStateOf(0L) }

    // ---- 재생기 ----
    val player = remember {
        ExoPlayer.Builder(context)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }
    DisposableEffect(player) { onDispose { player.release() } }
    var playing by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var speed by remember { mutableFloatStateOf(1f) }
    var aspect by remember { mutableFloatStateOf(0f) }
    var videoW by remember { mutableIntStateOf(0) }
    var videoH by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var ab by remember { mutableStateOf(AbRepeat()) }
    var look by remember { mutableStateOf(prefs.look()) }
    var appliedLook by remember { mutableStateOf(CutLook()) }

    // ---- 화면 상태 ----
    var controls by remember { mutableStateOf(true) }
    var touchedAt by remember { mutableLongStateOf(0L) }
    var scrubbing by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var lockTouchedAt by remember { mutableLongStateOf(0L) }
    var lockVisible by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(PlayPanel.NONE) }
    var fill by remember { mutableStateOf(false) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var barHeight by remember { mutableIntStateOf(0) }
    var hud by remember { mutableStateOf<String?>(null) }
    var hudJob by remember { mutableStateOf<Job?>(null) }
    var inPip by remember { mutableStateOf(false) }
    var manualOrientation by remember { mutableStateOf(false) }
    var heldFrom by remember { mutableStateOf<Float?>(null) }
    var lastSeekAt by remember { mutableLongStateOf(0L) }
    var lastSeekForward by remember { mutableStateOf(true) }
    val tapSeek = remember { TapSeek() }
    // 다른 화면(편집기 등)에 다녀와도 처음 요청한 자리로 되돌아가지 않게 기억해 둔다.
    var startUsed by rememberSaveable { mutableStateOf(false) }

    fun touch() { touchedAt = System.currentTimeMillis() }

    fun showHud(text: String, ms: Long = 900) {
        hud = text
        hudJob?.cancel()
        hudJob = scope.launch {
            delay(ms)
            hud = null
        }
    }

    // 동영상이 바뀔 때마다: 지난번에 보던 자리부터 연다.
    // (상태를 동영상마다 새로 만들지 않고 여기서 비운다: 재생기 리스너와 손짓이 같은 상태를 계속 보게.)
    LaunchedEffect(key) {
        val asked = req.startMs?.takeIf { !startUsed && index == req.index }
        startUsed = true
        positionMs = 0
        durationMs = 0
        error = null
        ab = AbRepeat()
        offsetMs = 0
        fileSegments = null
        scale = 1f
        pan = Offset.Zero
        val resume = asked ?: ResumePlan.startAt(prefs.book().marks[key])
        player.stop()
        if (!look.isDefault && look != appliedLook) {
            runCatching { player.setVideoEffects(LookEffects.of(look)) }
            appliedLook = look
        }
        player.setMediaItem(MediaItem.fromUri(item.uri))
        if (resume != null) player.seekTo(resume)
        player.prepare()
        player.playWhenReady = true
        if (asked == null && resume != null) showHud("이어 보기 · ${playerClock(resume)}부터", 2500)
    }
    // 화질 보정: 막대를 움직이는 동안 매번 다시 만들지 않게 잠깐 기다렸다가, 재생기를 멈춘 뒤에 바꾼다.
    LaunchedEffect(look) {
        if (look == appliedLook) return@LaunchedEffect
        delay(350)
        val at = player.currentPosition
        val wasPlaying = player.playWhenReady
        player.stop()
        runCatching { player.setVideoEffects(LookEffects.of(look)) }
        appliedLook = look
        player.seekTo(at)
        player.prepare()
        player.playWhenReady = wasPlaying
        prefs.saveLook(look)
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackParametersChanged(p: PlaybackParameters) { if (heldFrom == null) speed = p.speed }
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    videoW = (size.width * size.pixelWidthHeightRatio).roundToInt()
                    videoH = size.height
                    aspect = videoW.toFloat() / videoH
                }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state != Player.STATE_ENDED) return
                // 끝까지 봤으면 다음 동영상으로. 마지막이면 단추를 보여 준다.
                if (index < latestReq.items.lastIndex) index++ else controls = true
            }
            override fun onPlayerError(e: PlaybackException) {
                error = "이 동영상은 바로 재생할 수 없어요. 형식을 지원하지 않거나 파일을 열 수 없어요.\n" +
                    "도구 > 형식 바꾸기로 MP4로 바꾼 뒤 다시 열어 주세요.\n(${e.errorCodeName})"
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    // 재생 자리 읽기 · 구간 반복 · 보던 자리 적어 두기.
    LaunchedEffect(player, key) {
        var savedAt = 0L
        while (true) {
            positionMs = player.currentPosition
            if (player.duration > 0) durationMs = player.duration
            ab.loopTo(positionMs)?.let { player.seekTo(it) }
            val now = System.currentTimeMillis()
            if (player.isPlaying && now - savedAt > 5000) {
                savedAt = now
                prefs.mark(key, positionMs, durationMs)
            }
            delay(100)
        }
    }
    DisposableEffect(key) { onDispose { if (positionMs > 0) prefs.mark(key, positionMs, durationMs) } }
    LifecycleStartEffect(player) { onStopOrDispose { player.pause() } }
    // 재생 중에 2.5초 동안 손대지 않으면 단추를 숨긴다.
    LaunchedEffect(controls, playing, scrubbing, touchedAt) {
        if (controls && playing && !scrubbing) {
            delay(2500)
            controls = false
        }
    }
    LaunchedEffect(lockTouchedAt) {
        if (lockTouchedAt == 0L) return@LaunchedEffect
        lockVisible = true
        delay(2500)
        lockVisible = false
    }

    // ---- 창: 화면 전체, 켜 두기, 방향, 작은 창(PIP) ----
    DisposableEffect(activity) {
        val window = activity?.window
        val insets = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val beforeOrientation = activity?.requestedOrientation
        val beforeCutout = if (Build.VERSION.SDK_INT >= 28) window?.attributes?.layoutInDisplayCutoutMode else null
        insets?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets?.hide(WindowInsetsCompat.Type.systemBars())
        if (Build.VERSION.SDK_INT >= 28 && window != null) {
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        }
        val pipListener = Consumer<PictureInPictureModeChangedInfo> { inPip = it.isInPictureInPictureMode }
        (activity as? ComponentActivity)?.addOnPictureInPictureModeChangedListener(pipListener)
        onDispose {
            (activity as? ComponentActivity)?.removeOnPictureInPictureModeChangedListener(pipListener)
            insets?.show(WindowInsetsCompat.Type.systemBars())
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                window.attributes = window.attributes.apply {
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    if (Build.VERSION.SDK_INT >= 28 && beforeCutout != null) layoutInDisplayCutoutMode = beforeCutout
                }
            }
            if (beforeOrientation != null) activity.requestedOrientation = beforeOrientation
            if (Build.VERSION.SDK_INT >= 31) runCatching { activity?.setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build()) }
        }
    }
    DisposableEffect(playing) {
        val window = activity?.window
        if (playing) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {}
    }
    // 가로 영상은 가로로, 세로 영상은 세로로(직접 돌렸으면 그대로 둔다).
    LaunchedEffect(aspect, manualOrientation) {
        if (manualOrientation || aspect <= 0f) return@LaunchedEffect
        activity?.requestedOrientation = when {
            aspect > 1.05f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            aspect < 0.95f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    fun pipParams(): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < 26) return null
        val builder = PictureInPictureParams.Builder()
        // 안드로이드가 받는 비율은 1:2.39 ~ 2.39:1.
        if (aspect > 0f) builder.setAspectRatio(Rational((aspect.coerceIn(0.42f, 2.38f) * 1000).toInt(), 1000))
        if (Build.VERSION.SDK_INT >= 31) builder.setAutoEnterEnabled(playing)
        return builder.build()
    }
    // 재생 중에 홈으로 나가면 작은 창으로 이어서 본다(안드로이드 12부터).
    LaunchedEffect(playing, aspect) {
        if (Build.VERSION.SDK_INT >= 31) pipParams()?.let { runCatching { activity?.setPictureInPictureParams(it) } }
    }
    fun enterPip() {
        val params = pipParams() ?: return
        panel = PlayPanel.NONE
        controls = false
        if (runCatching { activity?.enterPictureInPictureMode(params) }.getOrNull() != true) showHud("이 기기에서는 작은 창을 쓸 수 없어요", 2000)
    }

    // ---- 밝기 · 음량 ----
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    fun brightness(): Float {
        val now = activity?.window?.attributes?.screenBrightness ?: -1f
        if (now >= 0f) return now
        return runCatching { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f).coerceIn(0f, 1f)
    }
    fun setBrightness(level: Float) {
        activity?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = level.coerceIn(0.01f, 1f) } }
        showHud(LevelSwipe.label("밝기", level))
    }
    fun volume(): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }
    fun setVolume(level: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max).roundToInt(), 0) }
        showHud(LevelSwipe.label("음량", level))
    }

    // ---- 손짓이 하는 일 ----
    fun seekTap(forward: Boolean) {
        val now = System.currentTimeMillis()
        val total = tapSeek.onTap(forward, now)
        lastSeekAt = now
        lastSeekForward = forward
        player.seekTo(TapSeek.clamp(player.currentPosition, if (forward) tapSeek.stepMs else -tapSeek.stepMs, durationMs))
        showHud((if (forward) "▶▶ " else "◀◀ ") + "${abs(total) / 1000}초", 700)
    }
    fun zoomBy(zoom: Float, move: Offset, size: IntSize) {
        val next = (scale * zoom).coerceIn(1f, 4f)
        scale = next
        pan = if (next <= 1f) Offset.Zero else {
            val maxX = size.width * (next - 1) / 2
            val maxY = size.height * (next - 1) / 2
            Offset((pan.x + move.x).coerceIn(-maxX, maxX), (pan.y + move.y).coerceIn(-maxY, maxY))
        }
    }
    fun holdSpeed(on: Boolean) {
        if (on) {
            if (!player.isPlaying) return
            heldFrom = player.playbackParameters.speed
            player.setPlaybackSpeed(2f)
            hudJob?.cancel()
            hud = "2배속 ▶▶ (손을 떼면 원래 속도)"
        } else {
            val back = heldFrom ?: return
            player.setPlaybackSpeed(back)
            heldFrom = null
            hud = null
        }
    }
    var pendingTap by remember { mutableStateOf<Job?>(null) }
    fun tap(at: Offset, size: IntSize) {
        if (panel != PlayPanel.NONE) {
            panel = PlayPanel.NONE
            return
        }
        val third = size.width / 3f
        val side = when {
            at.x < third -> false
            at.x > third * 2 -> true
            else -> null
        }
        // 두 번 탭 이동 바로 뒤에 같은 쪽을 또 누르면 이동을 이어 간다.
        if (side != null && side == lastSeekForward && System.currentTimeMillis() - lastSeekAt <= tapSeek.windowMs) {
            seekTap(side)
            return
        }
        val waiting = pendingTap
        if (waiting != null && waiting.isActive) {
            waiting.cancel()
            pendingTap = null
            when {
                side != null -> seekTap(side)
                scale > 1f -> { scale = 1f; pan = Offset.Zero }
                else -> if (player.isPlaying) player.pause() else player.play()
            }
        } else {
            pendingTap = scope.launch {
                delay(260)
                controls = !controls
                touch()
            }
        }
    }

    // ---- 자막·화질에서 이어지는 일 ----
    fun makeSubtitles() {
        scope.launch {
            UriAccess.keep(context, item.uri)
            runCatching { JobStarter.start(context, item.uri, item.name) }
                .onSuccess { showHud("자막 만들기를 맡겼어요. 되는 대로 여기에 나와요.", 3000) }
                .onFailure { showHud("자막 만들기를 맡기지 못했어요.", 3000) }
        }
    }
    val openSubtitle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val parsed = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { SubtitleFiles.parse(decodeSubtitleBytes(it.readBytes())) } }.getOrNull()
            }
            if (parsed.isNullOrEmpty()) showHud("자막을 읽지 못했어요 (SRT·SMI·ASS·VTT만 돼요)", 3000)
            else {
                fileSegments = parsed
                subsOn = true
                showHud("자막 ${parsed.size}줄을 불러왔어요", 2000)
            }
        }
    }
    fun saveWithLook() {
        if (durationMs <= 0 || videoW <= 0 || videoH <= 0) {
            showHud("동영상 정보를 아직 못 읽었어요. 잠시 뒤에 다시 눌러 주세요.", 2500)
            return
        }
        player.pause()
        scope.launch {
            val source = CutSource(key, item.name, durationMs, videoW, videoH)
            val id = System.currentTimeMillis()
            UriAccess.keep(context, item.uri)
            withContext(Dispatchers.IO) {
                app.cutProjects.save(
                    CutProject(id = id, title = CutProject.titleFrom(listOf(source)), sources = listOf(source), clips = CutTimeline.initial(listOf(source)), updatedAt = id, look = look),
                )
            }
            onOpenCut(id)
        }
    }
    fun applyOffsetToJob() {
        val id = jobId ?: return
        val shift = offsetMs
        scope.launch {
            app.store.replaceSegments(id, jobSegments.map { it.copy(startMs = (it.startMs + shift).coerceAtLeast(0), endMs = (it.endMs + shift).coerceAtLeast(1)) })
            offsetMs = 0
            showHud("자막 시각을 ${SubtitleShift.label(shift)} 옮겨 저장했어요", 2500)
        }
    }

    BackHandler {
        when {
            locked -> lockTouchedAt = System.currentTimeMillis()
            panel != PlayPanel.NONE -> panel = PlayPanel.NONE
            else -> onBack()
        }
    }

    val current = SubtitleLookup.at(segments, SubtitleShift.lookupMs(positionMs, offsetMs))
    val thumbs = app.thumbnails
    val seekPreview: suspend (Long) -> ImageBitmap? = remember(key) { { ms -> thumbs.frameAt(key, ms) } }

    Box(
        Modifier.fillMaxSize().background(Color.Black).onSizeChanged { box = it }
            .pointerInput(locked, inPip) {
                if (inPip) return@pointerInput
                if (locked) {
                    detectTapGestures(onTap = { lockTouchedAt = System.currentTimeMillis() })
                    return@pointerInput
                }
                val slop = viewConfiguration.touchSlop * 1.5f
                val edge = 28.dp.toPx()
                awaitEachGesture {
                    val start = awaitFirstDown().position
                    // 0 아직 모름, 1 좌우 이동, 2 밝기, 3 음량, 4 확대·끌기, 5 길게 눌러 2배속
                    var kind = 0
                    var startLevel = 0f
                    var startPosition = 0L
                    var dx = 0f
                    val hold = scope.launch {
                        delay(500)
                        if (kind == 0) {
                            kind = 5
                            holdSpeed(true)
                        }
                    }
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2 && (kind == 0 || kind == 4)) {
                                kind = 4
                                hold.cancel()
                                zoomBy(event.calculateZoom(), event.calculatePan(), size)
                                event.changes.forEach { it.consume() }
                                continue
                            }
                            // 단추 줄 넘기기처럼 다른 곳이 이미 받은 손짓이면 끼어들지 않는다.
                            if (kind == 0 && event.changes.any { it.isConsumed }) {
                                kind = -1
                                hold.cancel()
                            }
                            if (kind == -1) continue
                            val change = pressed.first()
                            val moved = change.position - start
                            if (kind == 0) {
                                kind = when {
                                    scale > 1f && moved.getDistance() > slop -> 4
                                    abs(moved.x) > slop && abs(moved.x) > abs(moved.y) -> 1
                                    abs(moved.y) > slop && start.y > edge && start.y < size.height - edge -> if (start.x < size.width / 2) 2 else 3
                                    else -> 0
                                }
                                when (kind) {
                                    1 -> startPosition = player.currentPosition
                                    2 -> startLevel = brightness()
                                    3 -> startLevel = volume()
                                }
                                if (kind != 0) hold.cancel()
                            }
                            when (kind) {
                                1 -> {
                                    dx = moved.x
                                    hudJob?.cancel()
                                    hud = SwipeSeek.label(startPosition, SwipeSeek.deltaMs(dx, size.width, durationMs), durationMs)
                                }
                                2 -> setBrightness(LevelSwipe.next(startLevel, moved.y, size.height))
                                3 -> setVolume(LevelSwipe.next(startLevel, moved.y, size.height))
                                4 -> if (pressed.size == 1) zoomBy(1f, change.positionChange(), size)
                            }
                            if (kind != 0) change.consume()
                        }
                    } finally {
                        hold.cancel()
                        if (kind == 5) holdSpeed(false)
                    }
                    when (kind) {
                        0 -> tap(start, size)
                        1 -> {
                            player.seekTo(SwipeSeek.target(startPosition, SwipeSeek.deltaMs(dx, size.width, durationMs), durationMs))
                            showHud(hud ?: "", 500)
                        }
                    }
                }
            },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = pan.x
                translationY = pan.y
            },
        ) {
            AndroidView(
                factory = { ctx -> PlayerView(ctx).apply { useController = false; this.player = player } },
                update = { v ->
                    if (v.player !== player) v.player = player
                    v.resizeMode = if (fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                },
                onRelease = { v -> v.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // 단추가 보이는 동안에는 자막을 아래 막대 위로 올려 서로 가리지 않게 한다.
        val showBar = controls && !locked && !inPip && panel == PlayPanel.NONE
        val lift by animateDpAsState(if (showBar) with(LocalDensity.current) { barHeight.toDp() } else 0.dp, label = "subtitleLift")
        if (subsOn) {
            SubtitleText(current?.displayText(mode)?.trim().orEmpty(), settings.subtitleStyle, box.width, box.height, Modifier.padding(bottom = lift))
        }
        if (inPip) return@Box

        hud?.takeIf { it.isNotEmpty() }?.let {
            Text(
                it,
                color = white,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.displayCutout).padding(top = 64.dp, start = 16.dp, end = 16.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        error?.let { message ->
            Column(
                Modifier.align(Alignment.Center).padding(24.dp).background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(12.dp)).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(message, color = white, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (index < req.items.lastIndex) Button(onClick = { index++ }) { Text("다음 동영상") }
                    TextButton(onClick = onBack) { Text("닫기") }
                }
            }
        }

        if (locked) {
            if (lockVisible) {
                Button(onClick = { locked = false; controls = true; touch() }, modifier = Modifier.align(Alignment.CenterStart).windowInsetsPadding(WindowInsets.displayCutout).padding(16.dp)) {
                    Icon(Icons.Filled.Lock, null)
                    Text(" 잠금 풀기")
                }
            }
            return@Box
        }

        AnimatedVisibility(showBar, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            var dragMs by remember { mutableStateOf<Long?>(null) }
            var preview by remember { mutableStateOf<ImageBitmap?>(null) }
            LaunchedEffect(dragMs == null) {
                // 진행바를 끄는 동안 0.2초마다 그 자리 장면을 읽어 온다.
                var shownFor: Long? = null
                while (dragMs != null) {
                    val at = dragMs
                    if (at != null && at != shownFor) {
                        preview = seekPreview(at)
                        shownFor = at
                    }
                    delay(200)
                }
                preview = null
            }
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)))
                        .windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로", tint = white) }
                    Column(Modifier.weight(1f)) {
                        Text(item.name, color = white, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val about = listOfNotNull(
                            if (req.items.size > 1) "${index + 1}/${req.items.size}" else null,
                            when {
                                segments.isNotEmpty() -> "자막 ${segments.size}줄"
                                job != null && job.stage != Stage.DONE -> "자막 ${job.stage.labelKo()}"
                                else -> "자막 없음"
                            },
                            if (!look.isDefault) "화질 보정 켬" else null,
                        ).joinToString(" · ")
                        Text(about, color = white.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                    if (segments.isEmpty() && job == null) TextButton(onClick = { touch(); makeSubtitles() }) { Text("자막 만들기") }
                    IconButton(onClick = { locked = true; panel = PlayPanel.NONE; lockTouchedAt = System.currentTimeMillis() }) { Icon(Icons.Filled.Lock, "화면 잠금", tint = white) }
                    Box {
                        var menu by remember { mutableStateOf(false) }
                        IconButton(onClick = { menu = true; touch() }) { Icon(Icons.Filled.MoreVert, "더 보기", tint = white) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("자막 파일 열기 (SRT·SMI·ASS·VTT)") }, onClick = { menu = false; openSubtitle.launch(arrayOf("*/*")) })
                            if (fileSegments != null) DropdownMenuItem(text = { Text("불러온 자막 닫기") }, onClick = { menu = false; fileSegments = null })
                            if (job != null && job.stage == Stage.DONE) {
                                DropdownMenuItem(text = { Text("자막 편집 화면에서 열기 (캡처·GIF)") }, onClick = { menu = false; player.pause(); onOpenJob(job.id, positionMs) })
                            }
                            DropdownMenuItem(text = { Text("이 화질로 저장 · 업스케일 (편집기)") }, onClick = { menu = false; saveWithLook() })
                            DropdownMenuItem(text = { Text("처음부터 보기") }, onClick = { menu = false; player.seekTo(0); player.play() })
                            if (Build.VERSION.SDK_INT >= 26) DropdownMenuItem(text = { Text("작은 창으로 보기") }, onClick = { menu = false; enterPip() })
                        }
                    }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val size = minOf(maxWidth / 340.dp, maxHeight / 76.dp).coerceIn(0.5f, 1.2f)
                    if (dragMs == null && error == null) {
                        val hasSubs = segments.isNotEmpty()
                        CenterButtons(
                            playing = playing,
                            scale = size,
                            onPrevious = {
                                touch()
                                if (hasSubs) player.seekTo((SubtitleLookup.previous(segments, positionMs - offsetMs)?.startMs ?: 0L) + offsetMs) else if (index > 0) index--
                            },
                            onBack = { touch(); player.seekTo(TapSeek.clamp(player.currentPosition, -JUMP_MS, durationMs)) },
                            onPlayPause = { touch(); if (player.isPlaying) player.pause() else player.play() },
                            onForward = { touch(); player.seekTo(TapSeek.clamp(player.currentPosition, JUMP_MS, durationMs)) },
                            onNext = {
                                touch()
                                if (hasSubs) SubtitleLookup.next(segments, positionMs - offsetMs)?.let { player.seekTo(it.startMs + offsetMs) } else if (index < req.items.lastIndex) index++
                            },
                            previousLabel = if (hasSubs) "이전 대사" else "이전 동영상",
                            nextLabel = if (hasSubs) "다음 대사" else "다음 동영상",
                        )
                    }
                }
                dragMs?.let { at ->
                    Column(Modifier.align(Alignment.CenterHorizontally), horizontalAlignment = Alignment.CenterHorizontally) {
                        preview?.let { Image(it, null, Modifier.width(160.dp).height(90.dp).clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop) }
                        Text(playerClock(at), color = white, style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
                Column(
                    Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                        .windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 8.dp).padding(bottom = 8.dp)
                        .onSizeChanged { barHeight = it.height },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(playerClock(dragMs ?: positionMs), color = white, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        Slider(
                            value = (dragMs ?: positionMs).coerceIn(0, durationMs.coerceAtLeast(0)).toFloat(),
                            onValueChange = { v -> if (dragMs == null) scrubbing = true; dragMs = v.toLong() },
                            onValueChangeFinished = {
                                dragMs?.let { touch(); player.seekTo(it) }
                                dragMs = null
                                scrubbing = false
                            },
                            valueRange = 0f..durationMs.coerceAtLeast(1).toFloat(),
                            enabled = durationMs > 0,
                            colors = SliderDefaults.colors(thumbColor = white, activeTrackColor = white, inactiveTrackColor = white.copy(alpha = 0.3f)),
                            modifier = Modifier.weight(1f).height(32.dp).padding(horizontal = 8.dp),
                        )
                        Text(if (durationMs > 0) playerClock(durationMs) else "--:--", color = white, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                        PlayChip("자막 목록", on = false) { panel = PlayPanel.SUBS }
                        PlayChip(
                            "자막: " + if (!subsOn) "끔" else when (mode) {
                                SubtitleMode.KOREAN -> "한글"
                                SubtitleMode.DUAL -> "둘 다"
                                SubtitleMode.SOURCE -> "원문"
                            },
                            on = subsOn,
                        ) {
                            touch()
                            // 한글 → 둘 다 → 원문 → 끔 → 한글
                            when {
                                !subsOn -> { subsOn = true; modeOverride = SubtitleMode.KOREAN }
                                mode == SubtitleMode.KOREAN -> modeOverride = SubtitleMode.DUAL
                                mode == SubtitleMode.DUAL -> modeOverride = SubtitleMode.SOURCE
                                else -> subsOn = false
                            }
                        }
                        PlayChip(if (offsetMs == 0L) "싱크" else "싱크 ${SubtitleShift.label(offsetMs)}", on = offsetMs != 0L) { panel = PlayPanel.SYNC }
                        PlayChip("화질", on = !look.isDefault) { panel = PlayPanel.LOOK }
                        PlayChip(ab.label(), on = ab.a != null) {
                            touch()
                            ab = ab.press(player.currentPosition)
                            showHud(
                                when {
                                    ab.active -> "구간 반복: ${ab.label()}"
                                    ab.a != null -> "반복 시작을 정했어요. 끝낼 자리에서 한 번 더 눌러 주세요."
                                    else -> "구간 반복을 껐어요"
                                },
                                1800,
                            )
                        }
                        PlayChip(speedLabel(speed), on = speed != 1f) { touch(); player.setPlaybackSpeed(nextSpeed(speed)) }
                        PlayChip(if (fill) "화면 맞추기" else "화면 채우기", on = fill) { touch(); fill = !fill }
                        PlayChip("회전", on = false) {
                            touch()
                            manualOrientation = true
                            activity?.requestedOrientation =
                                if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                        if (req.items.size > 1) PlayChip("목록 ${index + 1}/${req.items.size}", on = false) { panel = PlayPanel.QUEUE }
                    }
                }
            }
        }

        if (panel != PlayPanel.NONE) {
            PanelFrame(
                title = when (panel) {
                    PlayPanel.SUBS -> if (segments.isEmpty()) "자막" else "자막 ${segments.size}줄"
                    PlayPanel.SYNC -> "자막 싱크"
                    PlayPanel.LOOK -> "화질 보정"
                    else -> "재생 목록"
                },
                onClose = { panel = PlayPanel.NONE },
            ) {
                when (panel) {
                    PlayPanel.SUBS -> SubsPanel(
                        segments = segments,
                        mode = mode,
                        current = current,
                        job = job,
                        fromFile = fileSegments != null,
                        onSeek = { player.seekTo(it.startMs + offsetMs) },
                        onMake = ::makeSubtitles,
                        onOpenFile = { openSubtitle.launch(arrayOf("*/*")) },
                    )
                    PlayPanel.SYNC -> SyncPanel(
                        offsetMs = offsetMs,
                        onChange = { offsetMs = it },
                        canApply = jobId != null && fileSegments == null && latestSegments.isNotEmpty(),
                        onApply = ::applyOffsetToJob,
                    )
                    PlayPanel.LOOK -> LookPanel(look = look, onChange = { look = it.clamped() }, onSave = ::saveWithLook)
                    else -> QueuePanel(items = req.items, index = index, onPick = { index = it })
                }
            }
        }
    }
}

/** 아래 막대의 글자 단추. 켜져 있으면 더 밝게. */
@Composable
private fun PlayChip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.padding(end = 6.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = if (on) 0.32f else 0.14f))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
