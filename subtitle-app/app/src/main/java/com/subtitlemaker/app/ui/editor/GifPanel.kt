package com.subtitlemaker.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.capture.GalleryImages
import com.subtitlemaker.app.capture.GifOptions
import com.subtitlemaker.app.gif.GifPlan
import com.subtitlemaker.app.ui.ToolText

private val GIF_LENGTHS = listOf(2_000L to "2초", 3_000L to "3초", 5_000L to "5초", 10_000L to "10초", GifPlan.MAX_MS to "15초")
private val GIF_WIDTHS = listOf(320 to "작게 320", 480 to "보통 480", 640 to "크게 640")

/** 장면이 이보다 많으면 오래 걸린다고 알려 준다. */
private const val MANY_FRAMES = 100

/**
 * 영상의 한 구간을 GIF로 만드는 화면. 구간은 위의 플레이어로 장면을 찾아 "지금 위치로"로 잡는다.
 * [progress]: 만드는 중이면 진행률(0~1), 아니면 null. [subtitlesAvailable]: 넣을 자막이 있는지.
 */
@Composable
internal fun GifPanel(
    options: GifOptions,
    onOptions: (GifOptions) -> Unit,
    positionMs: Long,
    durationMs: Long,
    videoWidth: Int,
    videoHeight: Int,
    subtitlesAvailable: Boolean,
    progress: Float?,
    onSeek: (Long) -> Unit,
    onPreview: () -> Unit,
    onMake: () -> Unit,
    onCancel: () -> Unit,
    onClose: () -> Unit,
) {
    val making = progress != null
    fun range(r: Pair<Long, Long>) = onOptions(options.copy(startMs = r.first, endMs = r.second))
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
        PanelHeader("GIF 만들기", onClose)
        PanelNote("영상의 한 구간을 움직이는 그림(GIF)으로 만들어 ${GalleryImages.WHERE}에 저장해요. 한 번에 15초까지 만들 수 있어요.")

        SectionTitle("구간 · 위 영상에서 장면을 찾은 뒤 ‘지금 위치로’")
        RangeRow(
            "시작",
            ToolText.clock(options.startMs),
            enabled = !making,
            onStep = { delta ->
                val next = GifPlan.moveStart(options.startMs, options.endMs, options.startMs + delta, durationMs)
                range(next)
                onSeek(next.first)
            },
            onHere = { range(GifPlan.moveStart(options.startMs, options.endMs, positionMs, durationMs)) },
        )
        RangeRow(
            "끝",
            ToolText.clock(options.endMs),
            enabled = !making,
            onStep = { delta ->
                val next = GifPlan.moveEnd(options.startMs, options.endMs, options.endMs + delta, durationMs)
                range(next)
                onSeek(next.second)
            },
            onHere = { range(GifPlan.moveEnd(options.startMs, options.endMs, positionMs, durationMs)) },
        )
        ChoiceChips(GIF_LENGTHS, options.endMs - options.startMs, enabled = !making) { length ->
            range(GifPlan.withLength(options.startMs, length, durationMs))
        }
        Row(Modifier.padding(horizontal = 12.dp)) {
            OutlinedButton(onClick = onPreview, enabled = !making) { Text("구간 미리 보기") }
        }

        SectionTitle("크기")
        ChoiceChips(GIF_WIDTHS, options.width, enabled = !making) { onOptions(options.copy(width = it)) }
        SectionTitle("1초에 몇 장")
        ChoiceChips(GifPlan.FPS_CHOICES.map { it to "${it}장" }, options.fps, enabled = !making) { onOptions(options.copy(fps = it)) }

        SwitchRow("색 부드럽게", options.dither, hint = "색이 띠처럼 끊기는 것을 줄여요. 파일은 조금 커져요.", enabled = !making) {
            onOptions(options.copy(dither = it))
        }
        SwitchRow(
            "자막 넣기",
            options.subtitles && subtitlesAvailable,
            hint = if (subtitlesAvailable) null else "넣을 자막이 없거나, 이 영상에는 자막이 이미 들어 있어요.",
            enabled = subtitlesAvailable && !making,
        ) { onOptions(options.copy(subtitles = it)) }

        val (width, height) = GifPlan.size(videoWidth, videoHeight, options.width)
        val frames = GifPlan.frameCount(options.startMs, options.endMs, options.fps)
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("만들 GIF: " + ToolText.gifPlan(options.startMs, options.endMs, options.fps, width, height), style = MaterialTheme.typography.bodyMedium)
            if (frames > MANY_FRAMES) {
                Text("장면이 많아서 몇 분 걸릴 수 있어요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (progress != null) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("만드는 중 · ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = onCancel) { Text("그만두기") }
                }
                Text(
                    "이 화면을 열어 둔 채 기다려 주세요. 화면을 나가면 멈춰요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Button(onClick = onMake, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { Text("GIF 만들기") }
        }
    }
}
