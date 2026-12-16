package com.subtitlemaker.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.ui.AppIcons
import kotlinx.coroutines.delay

val PLAYBACK_SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** 영상 아래쪽 얇은 막대: 진행바(끄는 동안 장면 미리보기) + 단추 한 줄. */
@Composable
internal fun PlayerControls(
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    speed: Float,
    fill: Boolean,
    fullscreen: Boolean,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onScrubbing: (Boolean) -> Unit,
    onSpeed: () -> Unit,
    onToggleFill: () -> Unit,
    onToggleFullscreen: () -> Unit,
    seekPreview: suspend (Long) -> ImageBitmap?,
    modifier: Modifier = Modifier,
) {
    var dragMs by remember { mutableStateOf<Long?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(dragMs == null) {
        // 끄는 동안 0.2초마다 그 자리 장면을 읽어 온다.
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
    val white = Color.White
    Column(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))))
            .padding(horizontal = 4.dp),
    ) {
        dragMs?.let { at ->
            Column(Modifier.align(Alignment.CenterHorizontally), horizontalAlignment = Alignment.CenterHorizontally) {
                preview?.let {
                    Image(it, null, Modifier.width(160.dp).height(90.dp).clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
                }
                Text(playerClock(at), color = white, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
        val max = durationMs.coerceAtLeast(1).toFloat()
        Slider(
            value = (dragMs ?: positionMs).coerceIn(0, durationMs.coerceAtLeast(0)).toFloat(),
            onValueChange = { v -> if (dragMs == null) onScrubbing(true); dragMs = v.toLong() },
            onValueChangeFinished = {
                dragMs?.let(onSeek)
                dragMs = null
                onScrubbing(false)
            },
            valueRange = 0f..max,
            enabled = durationMs > 0,
            colors = SliderDefaults.colors(thumbColor = white, activeTrackColor = white, inactiveTrackColor = white.copy(alpha = 0.3f)),
            modifier = Modifier.fillMaxWidth().height(28.dp),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            IconButton(onClick = onPrevious) { Icon(AppIcons.SkipPrevious, "이전 대사", tint = white) }
            IconButton(onClick = onPlayPause) {
                Icon(if (playing) AppIcons.Pause else Icons.Filled.PlayArrow, if (playing) "일시정지" else "재생", tint = white)
            }
            IconButton(onClick = onNext) { Icon(AppIcons.SkipNext, "다음 대사", tint = white) }
            Text(
                "${playerClock(positionMs)} / ${if (durationMs > 0) playerClock(durationMs) else "--:--"}",
                color = white,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            TextButton(onClick = onSpeed) { Text(speedLabel(speed), color = white) }
            IconButton(onClick = onToggleFill) { Icon(AppIcons.AspectRatio, if (fill) "화면에 맞추기" else "화면 채우기", tint = white) }
            IconButton(onClick = onToggleFullscreen) {
                Icon(if (fullscreen) AppIcons.FullscreenExit else AppIcons.Fullscreen, if (fullscreen) "전체화면 끝내기" else "전체화면", tint = white)
            }
        }
    }
}

internal fun speedLabel(speed: Float): String {
    val s = if (speed % 1f == 0f) speed.toInt().toString() else speed.toString().trimEnd('0')
    return "${s}x"
}

internal fun nextSpeed(speed: Float): Float = PLAYBACK_SPEEDS[(PLAYBACK_SPEEDS.indexOfFirst { it >= speed - 0.001f }.coerceAtLeast(0) + 1) % PLAYBACK_SPEEDS.size]

/** 재생 시각: 1:05 또는 1:02:05. */
internal fun playerClock(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = total % 3600 / 60
    val sec = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
