package com.subtitlemaker.app.ui.play

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.cut.CutLook
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.displayText
import com.subtitlemaker.app.pipeline.labelKo
import com.subtitlemaker.app.play.PlayItem
import com.subtitlemaker.app.play.SubtitleShift
import com.subtitlemaker.app.ui.player.playerClock

/** 영상 위에 겹쳐 뜨는 판. 가로 화면에서는 오른쪽, 세로 화면에서는 아래쪽. 판 바깥(영상)을 누르면 닫힌다. */
@Composable
internal fun PanelFrame(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight
        val place = if (wide) Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(maxWidth * 0.46f)
        else Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(maxHeight * 0.5f)
        Column(
            place.background(Color(0xEE141414), if (wide) RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp) else RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                // 판의 빈 곳을 눌러도 아래 영상의 손짓(이동·밝기)이 움직이지 않게 여기서 받는다.
                .pointerInput(Unit) { detectTapGestures {} }
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(start = 14.dp, end = 6.dp, bottom = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "닫기", tint = Color.White) }
            }
            content()
        }
    }
}

/** 자막 목록: 줄을 누르면 그 장면으로 간다. 지금 나오는 줄은 밝게 표시하고 따라 내려간다. */
@Composable
internal fun SubsPanel(
    segments: List<Segment>,
    mode: SubtitleMode,
    current: Segment?,
    job: Job?,
    fromFile: Boolean,
    onSeek: (Segment) -> Unit,
    onMake: () -> Unit,
    onOpenFile: () -> Unit,
) {
    val white = Color.White
    if (segments.isEmpty()) {
        Column(Modifier.padding(end = 8.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val text = when {
                job == null -> "이 동영상에는 아직 자막이 없어요. 여기서 바로 자막 만들기를 맡길 수 있고, 가지고 있는 자막 파일을 열 수도 있어요."
                job.stage == Stage.FAILED -> "자막 만들기에 실패했어요. 홈 화면의 작업을 열면 까닭을 볼 수 있어요."
                job.stage == Stage.CANCELLED -> "자막 만들기를 멈춘 작업이에요. 홈 화면의 작업에서 다시 시작할 수 있어요."
                job.stage == Stage.DONE -> "자막 작업은 끝났지만 대사를 찾지 못했어요."
                else -> "자막을 만드는 중이에요 · ${job.stage.labelKo()} ${(job.progress * 100).toInt()}%\n받아쓴 부분부터 차례로 여기에 나와요."
            }
            Text(text, color = white, style = MaterialTheme.typography.bodyMedium)
            if (job == null) Button(onClick = onMake) { Text("자막 만들기") }
            OutlinedButton(onClick = onOpenFile) { Text("자막 파일 열기") }
        }
        return
    }
    val list = rememberLazyListState()
    val at = current?.let { c -> segments.indexOfFirst { it === c } } ?: -1
    LaunchedEffect(at) {
        // 손으로 넘기는 동안에는 따라가지 않는다.
        if (at >= 0 && !list.isScrollInProgress) list.animateScrollToItem((at - 2).coerceAtLeast(0))
    }
    if (fromFile) Text("불러온 자막 파일", color = white.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(end = 8.dp)) {
        itemsIndexed(segments) { i, seg ->
            val active = i == at
            Row(
                Modifier.fillMaxWidth().background(if (active) white.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(8.dp))
                    .clickable { onSeek(seg) }.padding(horizontal = 8.dp, vertical = 7.dp),
            ) {
                Text(playerClock(seg.startMs), color = white.copy(alpha = 0.6f), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(52.dp))
                Text(
                    seg.displayText(mode).trim(),
                    color = white,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (active) FontWeight.Bold else null,
                )
            }
        }
    }
}

/** 자막이 말보다 빠르거나 늦을 때 보는 동안만 밀어 맞춘다. 앱이 만든 자막이면 그 값으로 저장할 수도 있다. */
@Composable
internal fun SyncPanel(offsetMs: Long, onChange: (Long) -> Unit, canApply: Boolean, onApply: () -> Unit) {
    val white = Color.White
    Column(Modifier.padding(end = 8.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(SubtitleShift.label(offsetMs), color = white, style = MaterialTheme.typography.headlineSmall)
        Text("자막이 말보다 먼저 나오면 +(늦게), 늦게 나오면 -(빠르게)를 눌러 주세요.", color = white.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(-500L to "-0.5", -100L to "-0.1", 100L to "+0.1", 500L to "+0.5").forEach { (step, label) ->
                OutlinedButton(onClick = { onChange((offsetMs + step).coerceIn(-60_000, 60_000)) }, modifier = Modifier.weight(1f)) { Text(label, maxLines = 1) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = { onChange(0) }, enabled = offsetMs != 0L) { Text("0으로") }
            if (canApply) Button(onClick = onApply, enabled = offsetMs != 0L) { Text("이 값으로 자막 저장") }
        }
        if (canApply) Text("저장하면 자막 편집 화면과 내보내는 자막 파일에도 같은 시각이 쓰여요.", color = white.copy(alpha = 0.6f), style = MaterialTheme.typography.labelSmall)
    }
}

/** 보면서 바로 바꾸는 밝기·대비·채도·선명도. 편집기의 "화질" 탭과 같은 효과다. */
@Composable
internal fun LookPanel(look: CutLook, onChange: (CutLook) -> Unit, onSave: () -> Unit) {
    Column(Modifier.padding(end = 8.dp).verticalScroll(rememberScrollState())) {
        LookRow("밝기", look.brightness, -100f..100f) { onChange(look.copy(brightness = it)) }
        LookRow("대비", look.contrast, -100f..100f) { onChange(look.copy(contrast = it)) }
        LookRow("채도", look.saturation, -100f..100f) { onChange(look.copy(saturation = it)) }
        LookRow("선명도", look.sharpness, 0f..100f) { onChange(look.copy(sharpness = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onChange(CutLook()) }, enabled = !look.isDefault) { Text("모두 0으로") }
            Button(onClick = onSave) { Text("이 화질로 저장 · 업스케일") }
        }
        Text(
            "보는 동안에만 적용돼요(다음에 열어도 이 값이 남아요). 저장 단추를 누르면 편집기가 이 값을 가지고 열려, 업스케일까지 골라 새 동영상으로 만들 수 있어요.",
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun LookRow(label: String, value: Int, range: ClosedFloatingPointRange<Float>, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(52.dp))
        Slider(value = value.toFloat(), onValueChange = { onChange(Math.round(it)) }, valueRange = range, modifier = Modifier.weight(1f))
        Text(
            if (value > 0 && range.start < 0f) "+$value" else "$value",
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.width(44.dp).padding(start = 8.dp),
        )
    }
}

/** 이어서 틀 동영상들. 누르면 그 동영상으로 바꾼다. */
@Composable
internal fun QueuePanel(items: List<PlayItem>, index: Int, onPick: (Int) -> Unit) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (index - 2).coerceAtLeast(0))
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(end = 8.dp)) {
        itemsIndexed(items) { i, item ->
            val active = i == index
            Row(
                Modifier.fillMaxWidth().background(if (active) Color.White.copy(alpha = 0.16f) else Color.Transparent, RoundedCornerShape(8.dp))
                    .clickable { onPick(i) }.padding(horizontal = 8.dp, vertical = 9.dp),
            ) {
                Text("${i + 1}", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(32.dp))
                Text(
                    item.name,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (active) FontWeight.Bold else null,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
