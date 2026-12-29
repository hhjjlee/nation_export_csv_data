@file:OptIn(ExperimentalMaterial3Api::class)

package com.subtitlemaker.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.edit.CropRatio
import com.subtitlemaker.app.edit.VideoEdit
import com.subtitlemaker.app.ui.AppIcons
import com.subtitlemaker.app.ui.ToolText
import kotlin.math.max
import kotlin.math.roundToInt

private val EDIT_SPEEDS = VideoEdit.SPEEDS.map { it to VideoEdit.speedLabel(it) + "x" }

/**
 * 동영상 편집 화면: 구간·화면·속도와 소리·화질과 색·자막을 고르고 새 동영상을 만든다(원본은 그대로).
 * [frame]: 지금 재생 위치의 장면(미리보기에 쓴다). [busy]: 이 동영상으로 이미 다른 동영상을 만들고 있다.
 */
@Composable
internal fun EditPanel(
    edit: VideoEdit,
    onEdit: (VideoEdit) -> Unit,
    positionMs: Long,
    durationMs: Long,
    videoWidth: Int,
    videoHeight: Int,
    frame: ImageBitmap?,
    subtitlesAvailable: Boolean,
    busy: Boolean,
    onSeek: (Long) -> Unit,
    onPreview: () -> Unit,
    onMake: () -> Unit,
    onClose: () -> Unit,
) {
    /** 값을 쓸 수 있는 범위로 맞춰 넘긴다(영상 길이를 넘는 구간, 화면을 키우게 되는 해상도 등). */
    fun set(next: VideoEdit) = onEdit(next.normalized(durationMs, videoWidth, videoHeight))

    val known = videoWidth > 0 && videoHeight > 0
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
        PanelHeader("동영상 편집", onClose)
        PanelNote("원본은 그대로 두고, 고른 대로 새 동영상을 만들어 갤러리의 Movies/SubtitleApp 폴더에 저장해요.")
        EditPreview(frame, edit, videoWidth, videoHeight)

        SectionTitle("남길 구간")
        val end = edit.endMs ?: durationMs
        if (durationMs > 0) {
            RangeSlider(
                value = edit.startMs.toFloat()..end.toFloat(),
                onValueChange = { r ->
                    val start = r.start.roundToInt().toLong()
                    val stop = r.endInclusive.roundToInt().toLong()
                    val movedStart = start != edit.startMs
                    val next = edit.copy(startMs = start, endMs = stop).normalized(durationMs, videoWidth, videoHeight)
                    onEdit(next)
                    // 끄는 쪽의 장면을 위 영상에서 바로 보여 준다.
                    onSeek(if (movedStart) next.startMs else next.endMs ?: durationMs)
                },
                valueRange = 0f..durationMs.toFloat(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
        RangeRow(
            "시작",
            ToolText.clock(edit.startMs),
            onStep = { delta ->
                val next = edit.withStart(edit.startMs + delta, durationMs)
                set(next)
                onSeek(next.startMs)
            },
            onHere = { set(edit.withStart(positionMs, durationMs)) },
        )
        RangeRow(
            "끝",
            if (edit.endMs == null) "영상 끝" else ToolText.clock(end),
            onStep = { delta ->
                val next = edit.withEnd(end + delta, durationMs)
                set(next)
                onSeek(next.endMs ?: durationMs)
            },
            onHere = { set(edit.withEnd(positionMs, durationMs)) },
        )
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onPreview) { Text("구간 미리 보기") }
            TextButton(onClick = { set(edit.copy(startMs = 0, endMs = null)) }, enabled = edit.trimmed) { Text("처음부터 끝까지") }
        }

        SectionTitle("화면")
        ChoiceChips(CropRatio.entries.map { it to it.label }, edit.crop) { set(edit.copy(crop = it)) }
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { set(edit.copy(rotation = (edit.rotation + 90) % 360)) }) {
                Icon(AppIcons.RotateRight, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(if (edit.rotation == 0) "오른쪽으로 돌리기" else "오른쪽으로 돌리기 · ${edit.rotation}°", modifier = Modifier.padding(start = 6.dp), maxLines = 1)
            }
            FilterChip(
                selected = edit.flip,
                onClick = { set(edit.copy(flip = !edit.flip)) },
                label = { Text("좌우 뒤집기", maxLines = 1) },
                leadingIcon = { Icon(AppIcons.Flip, contentDescription = null, modifier = Modifier.size(18.dp)) },
            )
        }

        SectionTitle("속도 · 소리")
        ChoiceChips(EDIT_SPEEDS, edit.speed) { set(edit.copy(speed = it)) }
        SwitchRow("소리 없애기", edit.mute) { set(edit.copy(mute = it)) }

        SectionTitle("화질")
        val current = if (known) edit.copy(shortSide = null).resultSize(videoWidth, videoHeight) else null
        val sizes: List<Pair<Int?, String>> = listOf<Pair<Int?, String>>(null to (current?.let { "그대로 ${it.first}×${it.second}" } ?: "그대로")) +
            (if (known) edit.resolutions(videoWidth, videoHeight) else VideoEdit.RESOLUTIONS).map { it to "${it}p" }
        ChoiceChips(sizes, edit.shortSide) { set(edit.copy(shortSide = it)) }

        SectionTitle("색")
        LevelSlider("밝기", edit.brightness) { set(edit.copy(brightness = it)) }
        LevelSlider("대비", edit.contrast) { set(edit.copy(contrast = it)) }
        LevelSlider("채도", edit.saturation, enabled = !edit.grayscale) { set(edit.copy(saturation = it)) }
        SwitchRow("흑백으로", edit.grayscale) { set(edit.copy(grayscale = it)) }
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton(
                onClick = { set(edit.copy(brightness = 0, contrast = 0, saturation = 0, grayscale = false)) },
                enabled = edit.brightness != 0 || edit.contrast != 0 || edit.saturation != 0 || edit.grayscale,
            ) { Text("색을 처음 값으로") }
        }

        SectionTitle("자막")
        SwitchRow(
            "자막 넣기",
            edit.subtitles && subtitlesAvailable,
            hint = if (subtitlesAvailable) "지금 고른 자막(한국어·원문)을 화면에 그려 넣어요." else "넣을 자막이 없거나, 이 영상에는 자막이 이미 들어 있어요.",
            enabled = subtitlesAvailable,
        ) { set(edit.copy(subtitles = it)) }

        // 만들 동영상에 실제로 들어가는 설정(자막을 넣을 수 없으면 빼고 본다).
        val effective = (if (subtitlesAvailable) edit else edit.copy(subtitles = false)).normalized(durationMs, videoWidth, videoHeight)
        Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(effective.summary(), style = MaterialTheme.typography.bodyMedium)
                Text(
                    "만들 동영상: " + ToolText.editResult(if (known) effective.resultSize(videoWidth, videoHeight) else null, effective.outputDurationMs(durationMs)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Button(onClick = onMake, enabled = !busy && !effective.isNoOp(), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text("편집한 동영상 만들기")
        }
        PanelNote(
            when {
                busy -> "이 동영상으로 이미 다른 동영상을 만들고 있어요. 끝난 뒤에 눌러 주세요."
                effective.isNoOp() -> "아직 바꾼 것이 없어요. 위에서 하나라도 고르면 만들 수 있어요."
                else -> "다른 화면으로 가거나 앱을 나가도 계속 만들어요. 다 되면 알림으로 알려 드려요."
            },
        )
    }
}

/** -100 ~ 100 값을 고르는 막대. 가운데(0)가 그대로다. */
@Composable
private fun LevelSlider(label: String, value: Int, enabled: Boolean = true, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(40.dp))
        Slider(
            value = value.toFloat(),
            onValueChange = { v ->
                // 가운데 근처에서는 0에 붙여 "그대로"로 돌아가기 쉽게 한다.
                val next = v.roundToInt()
                onChange(if (next in -4..4) 0 else next)
            },
            valueRange = -100f..100f,
            enabled = enabled,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        Text(if (value > 0) "+$value" else value.toString(), style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(40.dp))
    }
}

/**
 * 편집 결과를 미리 보여 주는 작은 그림: 돌리기·뒤집기·화면 비율·색을 지금 장면에 그대로 적용한다.
 * 구간·속도·소리·해상도는 그림으로 보일 수 없어 반영하지 않는다. 색은 실제 결과와 조금 다를 수 있다.
 */
@Composable
private fun EditPreview(frame: ImageBitmap?, edit: VideoEdit, videoWidth: Int, videoHeight: Int) {
    val ratio = if (videoWidth > 0 && videoHeight > 0) {
        val (w, h) = edit.copy(shortSide = null).resultSize(videoWidth, videoHeight)
        (w.toFloat() / h).coerceIn(0.4f, 2.6f)
    } else {
        16f / 9f
    }
    val filter = remember(edit.brightness, edit.contrast, edit.saturation, edit.grayscale) { ColorFilter.colorMatrix(ColorMatrix(edit.colorMatrix())) }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.height(132.dp).aspectRatio(ratio).clip(RoundedCornerShape(6.dp)).background(Color.Black)) {
            val image = frame ?: return@Canvas
            // 돌린 뒤의 그림이 결과 화면을 꽉 채우도록 키우고(넘치는 곳은 잘린다), 돌린 다음 좌우를 뒤집는다.
            val turned = edit.rotation % 180 != 0
            val sourceWidth = if (turned) image.height else image.width
            val sourceHeight = if (turned) image.width else image.height
            val fit = max(size.width / sourceWidth, size.height / sourceHeight)
            withTransform({
                translate(size.width / 2f, size.height / 2f)
                scale(if (edit.flip) -fit else fit, fit, pivot = Offset.Zero)
                rotate(edit.rotation.toFloat(), pivot = Offset.Zero)
            }) {
                drawImage(image, topLeft = Offset(-image.width / 2f, -image.height / 2f), colorFilter = filter)
            }
        }
        Text(
            if (frame == null) "미리보기를 읽는 중…" else "미리보기(화면·색) · 실제 결과와 조금 다를 수 있어요",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
