package com.subtitlemaker.app.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.subtitlemaker.app.capture.ScreenCopy
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleLookup
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.SubtitleStyle
import com.subtitlemaker.app.model.TapSeek
import com.subtitlemaker.app.model.displayText
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 영상 + 자막 + 컨트롤(가운데 단추 다섯 개와 아래 막대). 한 번 탭: 컨트롤 보이기/숨기기.
 * 왼쪽·오른쪽을 두 번 탭: 10초씩 이동(이어 누르면 쌓임). 두 손가락: 확대(1~4배)·이동, 확대한 채 가운데 두 번 탭: 원래대로.
 * [tools]를 주면 아래 막대에 캡처·GIF·편집 단추가 생긴다.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPlayerBox(
    player: ExoPlayer,
    segments: List<Segment>,
    mode: SubtitleMode,
    style: SubtitleStyle,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    seekPreview: suspend (Long) -> ImageBitmap?,
    modifier: Modifier = Modifier,
    tools: PlayerTools? = null,
) {
    val sorted = remember(segments) { segments.sortedBy { it.startMs } }
    // 화면 복사(캡처)에 쓸 플레이어 뷰. 그리는 데는 쓰지 않으므로 상태로 두지 않는다.
    val viewHolder = remember { arrayOfNulls<PlayerView>(1) }
    var barHeight by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    var positionMs by remember { mutableLongStateOf(player.currentPosition) }
    var durationMs by remember { mutableLongStateOf(player.duration.coerceAtLeast(0)) }
    var speed by remember { mutableFloatStateOf(player.playbackParameters.speed) }
    var fill by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var scrubbing by remember { mutableStateOf(false) }
    var touchedAt by remember { mutableLongStateOf(0L) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var seekBadge by remember { mutableStateOf<String?>(null) }
    var badgeJob by remember { mutableStateOf<Job?>(null) }
    var lastSeekAt by remember { mutableLongStateOf(0L) }
    var lastSeekForward by remember { mutableStateOf(true) }
    val tapSeek = remember { TapSeek() }
    val scope = rememberCoroutineScope()

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackParametersChanged(p: PlaybackParameters) { speed = p.speed }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition
            if (player.duration > 0) durationMs = player.duration
            delay(100)
        }
    }
    // 재생 중에 2.5초 동안 손대지 않으면 컨트롤을 숨긴다.
    LaunchedEffect(controls, playing, scrubbing, touchedAt) {
        if (controls && playing && !scrubbing) {
            delay(2500)
            controls = false
        }
    }

    fun touch() { touchedAt = System.currentTimeMillis() }

    fun seekTap(forward: Boolean) {
        val now = System.currentTimeMillis()
        val total = tapSeek.onTap(forward, now)
        lastSeekAt = now
        lastSeekForward = forward
        player.seekTo(TapSeek.clamp(player.currentPosition, if (forward) tapSeek.stepMs else -tapSeek.stepMs, durationMs))
        seekBadge = (if (forward) "▶▶ " else "◀◀ ") + "${abs(total) / 1000}초"
        badgeJob?.cancel()
        badgeJob = scope.launch {
            delay(700)
            seekBadge = null
        }
    }

    Box(
        modifier.background(Color.Black).onSizeChanged { box = it }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val next = (scale * zoom).coerceIn(1f, 4f)
                    scale = next
                    offset = if (next <= 1f) Offset.Zero else {
                        val maxX = size.width * (next - 1) / 2
                        val maxY = size.height * (next - 1) / 2
                        Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
                    }
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { p ->
                        val third = size.width / 3f
                        val side = when { p.x < third -> false; p.x > third * 2 -> true; else -> null }
                        // 두 번 탭 이동 바로 뒤에 같은 쪽을 또 누르면 이동을 이어 간다.
                        if (side != null && side == lastSeekForward && System.currentTimeMillis() - lastSeekAt <= tapSeek.windowMs) {
                            seekTap(side)
                        } else {
                            controls = !controls
                            touch()
                        }
                    },
                    onDoubleTap = { p ->
                        val third = size.width / 3f
                        when {
                            p.x < third -> seekTap(false)
                            p.x > third * 2 -> seekTap(true)
                            scale > 1f -> { scale = 1f; offset = Offset.Zero }
                            else -> { if (player.isPlaying) player.pause() else player.play() }
                        }
                    },
                )
            },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
        ) {
            AndroidView(
                factory = { ctx -> PlayerView(ctx).apply { useController = false; this.player = player }.also { viewHolder[0] = it } },
                update = { v ->
                    if (v.player !== player) v.player = player
                    v.resizeMode = if (fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                },
                onRelease = { v ->
                    v.player = null
                    if (viewHolder[0] === v) viewHolder[0] = null
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        // 컨트롤이 보이는 동안에는 자막을 아래 막대 위로 올려 서로 가리지 않게 한다.
        val lift by animateDpAsState(if (controls) with(LocalDensity.current) { barHeight.toDp() } else 0.dp, label = "subtitleLift")
        SubtitleText(
            SubtitleLookup.at(sorted, positionMs)?.displayText(mode)?.trim().orEmpty(),
            style,
            box.width,
            box.height,
            Modifier.padding(bottom = lift),
        )
        seekBadge?.let {
            // 가운데 단추를 가리지 않게 위쪽에 띄운다.
            Text(
                it,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(BiasAlignment(if (it.startsWith("▶")) 0.85f else -0.85f, -0.7f))
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        tools?.notice?.let {
            // 캡처 결과: 전체화면에서도 보이게 플레이어 위에 띄운다(읽어 주기 기능에도 알린다).
            Text(
                it,
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 12.dp, vertical = 10.dp)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 6.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            PlayerControls(
                playing = playing,
                positionMs = positionMs,
                durationMs = durationMs,
                speed = speed,
                fill = fill,
                fullscreen = fullscreen,
                onPlayPause = { touch(); if (player.isPlaying) player.pause() else player.play() },
                onPrevious = { touch(); (SubtitleLookup.previous(sorted, positionMs)?.startMs ?: 0L).let(player::seekTo) },
                onNext = { touch(); SubtitleLookup.next(sorted, positionMs)?.let { player.seekTo(it.startMs) } },
                onJump = { delta -> touch(); player.seekTo(TapSeek.clamp(player.currentPosition, delta, durationMs)) },
                onSeek = { touch(); player.seekTo(it) },
                onScrubbing = { scrubbing = it },
                onSpeed = { touch(); player.setPlaybackSpeed(nextSpeed(speed)) },
                onToggleFill = { touch(); fill = !fill },
                onToggleFullscreen = { touch(); onToggleFullscreen() },
                seekPreview = seekPreview,
                tools = tools,
                // 캡처할 장면이 흘러가지 않게, 단추를 누른 순간 멈춘다.
                onCaptureMenu = { touch(); player.pause() },
                onCapture = { withSubtitle ->
                    tools?.onCapture?.invoke(withSubtitle) { viewHolder[0]?.let { v -> ScreenCopy.of(v, player.videoSize) } }
                },
                onBarHeight = { barHeight = it },
            )
        }
    }
}
