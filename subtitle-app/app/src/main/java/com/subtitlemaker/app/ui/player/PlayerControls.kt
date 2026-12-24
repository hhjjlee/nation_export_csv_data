package com.subtitlemaker.app.ui.player

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.ui.AppIcons
import kotlin.math.min
import kotlinx.coroutines.delay

val PLAYBACK_SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

/** 가운데 ⏪ ⏩ 단추가 한 번에 옮기는 시간. */
const val JUMP_MS = 10_000L

/**
 * 플레이어 아래 막대의 캡처·GIF·편집 단추가 할 일.
 * [subtitlesDefault]: 캡처 메뉴에서 표시해 둘 선택(마지막으로 고른 값).
 * [subtitlesAvailable]: 넣을 자막이 있는지. 없으면 캡처 단추가 묻지 않고 바로 화면만 저장한다.
 * [notice]: 플레이어 위에 잠깐 띄울 말(캡처 저장 중, 저장했어요). 전체화면에서도 보인다.
 * [onCapture]: 자막을 넣을지와, 지금 화면에 보이는 장면을 영상 원래 크기로 복사해 오는 방법.
 */
class PlayerTools(
    val subtitlesDefault: Boolean,
    val subtitlesAvailable: Boolean,
    val notice: String?,
    val onCapture: (withSubtitle: Boolean, screen: suspend () -> Bitmap?) -> Unit,
    val onGif: () -> Unit,
    val onEdit: () -> Unit,
)

/**
 * 영상 위 컨트롤. 가운데: 이전 대사 · 10초 뒤로 · 재생 · 10초 앞으로 · 다음 대사.
 * 아래 막대: 진행바(끄는 동안 장면 미리보기) + 캡처·GIF·편집·속도·화면 맞춤·전체화면.
 * [onBarHeight]: 아래 막대의 높이(px). 자막을 그 위로 올리는 데 쓴다.
 */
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
    onJump: (Long) -> Unit,
    onSeek: (Long) -> Unit,
    onScrubbing: (Boolean) -> Unit,
    onSpeed: () -> Unit,
    onToggleFill: () -> Unit,
    onToggleFullscreen: () -> Unit,
    seekPreview: suspend (Long) -> ImageBitmap?,
    tools: PlayerTools?,
    onCaptureMenu: () -> Unit,
    onCapture: (Boolean) -> Unit,
    onBarHeight: (Int) -> Unit,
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
    BoxWithConstraints(modifier.fillMaxSize()) {
        // 좁거나 납작한 영상에서는 가운데 단추를 줄인다.
        val scale = min(maxWidth / CENTER_WIDTH, (maxHeight - BAR_HEIGHT) / CENTER_HEIGHT).coerceIn(0.5f, 1.2f)
        val compact = maxWidth < 330.dp
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                // 진행바를 끄는 동안에는 장면 미리보기가 보이게 가운데 단추를 치운다.
                if (dragMs == null) CenterButtons(playing, scale, onPrevious, { onJump(-JUMP_MS) }, onPlayPause, { onJump(JUMP_MS) }, onNext)
            }
            dragMs?.let { at ->
                Column(Modifier.align(Alignment.CenterHorizontally), horizontalAlignment = Alignment.CenterHorizontally) {
                    preview?.let {
                        Image(it, null, Modifier.width(160.dp).height(90.dp).clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
                    }
                    Text(playerClock(at), color = white, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
            Column(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
                    .padding(horizontal = if (compact) 2.dp else 6.dp)
                    .onSizeChanged { onBarHeight(it.height) },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(playerClock(dragMs ?: positionMs), color = white, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                        modifier = Modifier.padding(start = 4.dp))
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
                        modifier = Modifier.weight(1f).height(28.dp).padding(horizontal = 6.dp),
                    )
                    Text(if (durationMs > 0) playerClock(durationMs) else "--:--", color = white, style = MaterialTheme.typography.labelMedium,
                        maxLines = 1, modifier = Modifier.padding(end = 4.dp))
                }
                val button = if (compact) 36.dp else 40.dp
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides button) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (tools != null) {
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(
                                    onClick = {
                                        onCaptureMenu()
                                        if (tools.subtitlesAvailable) menu = true else onCapture(false)
                                    },
                                    modifier = Modifier.size(button),
                                ) {
                                    Icon(AppIcons.Camera, "장면 캡처", tint = white)
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    CaptureChoice("화면만 저장", !tools.subtitlesDefault) { menu = false; onCapture(false) }
                                    CaptureChoice("자막 넣어 저장", tools.subtitlesDefault) { menu = false; onCapture(true) }
                                }
                            }
                            BarText("GIF", "GIF 만들기", button, bold = true, onClick = tools.onGif)
                            IconButton(onClick = tools.onEdit, modifier = Modifier.size(button)) { Icon(AppIcons.Cut, "동영상 편집", tint = white) }
                        }
                        Spacer(Modifier.weight(1f))
                        BarText(speedLabel(speed), "재생 속도", button, bold = false, onClick = onSpeed)
                        // 좁은 화면에서는 자리가 모자라 화면 채우기 단추를 뺀다(전체화면에서는 보인다).
                        if (!compact) {
                            IconButton(onClick = onToggleFill, modifier = Modifier.size(button)) {
                                Icon(AppIcons.AspectRatio, if (fill) "화면에 맞추기" else "화면 채우기", tint = white)
                            }
                        }
                        IconButton(onClick = onToggleFullscreen, modifier = Modifier.size(button)) {
                            Icon(if (fullscreen) AppIcons.FullscreenExit else AppIcons.Fullscreen, if (fullscreen) "전체화면 끝내기" else "전체화면", tint = white)
                        }
                    }
                }
            }
        }
    }
}

/** 가운데 단추 다섯 개. 재생이 가장 크고, 바깥으로 갈수록 작다. */
@Composable
internal fun CenterButtons(
    playing: Boolean,
    scale: Float,
    onPrevious: () -> Unit,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onForward: () -> Unit,
    onNext: () -> Unit,
    previousLabel: String = "이전 대사",
    nextLabel: String = "다음 대사",
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp * scale)) {
        RoundButton(AppIcons.SkipPrevious, previousLabel, 44.dp * scale, 26.dp * scale, onClick = onPrevious)
        RoundButton(AppIcons.FastRewind, "10초 뒤로", 52.dp * scale, 24.dp * scale, caption = "10", onClick = onBack)
        RoundButton(
            if (playing) AppIcons.Pause else Icons.Filled.PlayArrow,
            if (playing) "일시정지" else "재생",
            68.dp * scale,
            40.dp * scale,
            onClick = onPlayPause,
        )
        RoundButton(AppIcons.FastForward, "10초 앞으로", 52.dp * scale, 24.dp * scale, caption = "10", onClick = onForward)
        RoundButton(AppIcons.SkipNext, nextLabel, 44.dp * scale, 26.dp * scale, onClick = onNext)
    }
}

/** 반투명 검은 동그라미 위의 흰 아이콘. [caption]: 아이콘 아래 작은 글자(몇 초인지). */
@Composable
private fun RoundButton(icon: ImageVector, label: String, size: Dp, iconSize: Dp, caption: String? = null, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f))
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (caption == null) {
            Icon(icon, label, Modifier.size(iconSize), tint = Color.White)
        } else {
            val captionSize = with(LocalDensity.current) { (size * 0.2f).toSp() }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, label, Modifier.size(iconSize), tint = Color.White)
                Text(caption, color = Color.White, fontSize = captionSize, lineHeight = captionSize, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** 아래 막대의 글자 단추(GIF, 속도): 글자 폭만큼만 자리를 쓴다. */
@Composable
private fun BarText(text: String, label: String, height: Dp, bold: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(height).clip(RoundedCornerShape(50)).clickable(onClickLabel = label, role = Role.Button, onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = if (bold) FontWeight.Bold else null, maxLines = 1)
    }
}

/** 캡처 메뉴 한 줄. 지난번에 고른 쪽에 표시를 해 둔다. */
@Composable
private fun CaptureChoice(text: String, lastUsed: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(AppIcons.Camera, null) },
        trailingIcon = if (lastUsed) { { Icon(Icons.Filled.Check, "지난번에 고른 것") } } else null,
        onClick = onClick,
    )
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

/** 가운데 단추 다섯 개가 제 크기로 들어가는 폭·높이, 아래 막대의 대략적인 높이. */
private val CENTER_WIDTH = 340.dp
private val CENTER_HEIGHT = 76.dp
private val BAR_HEIGHT = 70.dp
