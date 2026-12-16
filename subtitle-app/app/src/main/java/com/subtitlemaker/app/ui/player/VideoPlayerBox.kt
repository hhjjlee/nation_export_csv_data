package com.subtitlemaker.app.ui.player

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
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
 * 영상 + 자막 + 얇은 컨트롤. 한 번 탭: 컨트롤 보이기/숨기기. 왼쪽·오른쪽을 두 번 탭: 10초씩 이동(이어 누르면 쌓임).
 * 두 손가락: 확대(1~4배)·이동, 확대한 채 가운데 두 번 탭: 원래대로.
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
) {
    val sorted = remember(segments) { segments.sortedBy { it.startMs } }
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
                factory = { ctx -> PlayerView(ctx).apply { useController = false; this.player = player } },
                update = { v ->
                    if (v.player !== player) v.player = player
                    v.resizeMode = if (fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                },
                onRelease = { v -> v.player = null },
                modifier = Modifier.fillMaxSize(),
            )
        }
        SubtitleText(
            SubtitleLookup.at(sorted, positionMs)?.displayText(mode)?.trim().orEmpty(),
            style,
            box.width,
            box.height,
        )
        seekBadge?.let {
            Text(
                it,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.align(if (it.startsWith("▶")) Alignment.CenterEnd else Alignment.CenterStart).padding(24.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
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
                onSeek = { touch(); player.seekTo(it) },
                onScrubbing = { scrubbing = it },
                onSpeed = { touch(); player.setPlaybackSpeed(nextSpeed(speed)) },
                onToggleFill = { touch(); fill = !fill },
                onToggleFullscreen = { touch(); onToggleFullscreen() },
                seekPreview = seekPreview,
            )
        }
    }
}
