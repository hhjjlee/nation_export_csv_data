@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.subtitlemaker.app.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.BurnInState
import com.subtitlemaker.app.export.JobOutput
import com.subtitlemaker.app.ui.player.playerClock
import com.subtitlemaker.app.ui.thumb.Thumbnails

private val WORKING = setOf(Stage.COPYING, Stage.EXTRACTING, Stage.TRANSCRIBING, Stage.TRANSLATING)

/** 작업 한 칸에 필요한 것. */
internal class TileInfo(
    val job: Job,
    val output: JobOutput?,
    val status: String,
    val marks: List<JobMark>,
    val burn: BurnInState?,
    val selecting: Boolean,
    val checked: Boolean,
)

/** 썸네일(못 읽으면 어두운 빈 칸) + 오른쪽 아래 길이. 누르면 [onTap]. */
@Composable
internal fun JobThumb(info: TileInfo, thumbnails: Thumbnails, modifier: Modifier, onTap: () -> Unit) {
    val cover by produceState<Thumbnails.Cover?>(null, info.job.id, info.output?.burnedUri, info.job.videoPath) {
        value = thumbnails.cover(info.job, info.output)
    }
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(Color(0xFF2B2B2B)).clickable(onClick = onTap)) {
        cover?.let { Image(it.image, contentDescription = "장면 미리보기", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (info.job.durationMs > 0) {
            Text(
                playerClock(info.job.durationMs),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
        if (info.job.stage in WORKING) {
            LinearProgressIndicator(progress = { info.job.progress }, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp))
        }
    }
}

@Composable
private fun cardColors(checked: Boolean) =
    if (checked) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors()

/** 목록 보기: 왼쪽 작은 썸네일 + 지금까지의 카드 내용. */
@Composable
internal fun JobListRow(info: TileInfo, thumbnails: Thumbnails, onClick: () -> Unit, onLongClick: () -> Unit, onThumb: () -> Unit) {
    val job = info.job
    Card(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick), colors = cardColors(info.checked)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (info.selecting) {
                Checkbox(checked = info.checked, onCheckedChange = { onClick() })
                Spacer(Modifier.width(4.dp))
            }
            JobThumb(info, thumbnails, Modifier.size(width = 112.dp, height = 64.dp), onTap = { if (info.selecting) onClick() else onThumb() })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(job.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(info.status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (info.marks.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        info.marks.forEach { MarkChip(it) }
                    }
                }
                if (job.stage in WORKING) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth())
                }
                BurnLine(info.burn)
            }
        }
    }
}

/** 격자 보기: 16:9 썸네일 + 이름 2줄 + 상태 1줄 + 표시를 한 줄로. */
@Composable
internal fun JobGridTile(info: TileInfo, thumbnails: Thumbnails, compact: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, onThumb: () -> Unit) {
    Card(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick), colors = cardColors(info.checked)) {
        Box {
            JobThumb(info, thumbnails, Modifier.fillMaxWidth().aspectRatio(16f / 9f), onTap = { if (info.selecting) onClick() else onThumb() })
            if (info.selecting) Checkbox(checked = info.checked, onCheckedChange = { onClick() }, modifier = Modifier.align(Alignment.TopStart))
        }
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                info.job.displayName,
                style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(info.status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (info.marks.isNotEmpty()) {
                Text(
                    info.marks.joinToString(" ") { m ->
                        when (m.tone) {
                            MarkTone.DONE -> "✓${m.text}"
                            MarkTone.WARN -> "⚠${m.text}"
                            MarkTone.INFO -> m.text
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (info.marks.any { it.tone == MarkTone.WARN }) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!compact) BurnLine(info.burn)
        }
    }
}

@Composable
private fun BurnLine(burn: BurnInState?) {
    burn ?: return
    Spacer(Modifier.height(4.dp))
    Text(burn.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (burn.running) {
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(progress = { burn.progress }, modifier = Modifier.fillMaxWidth())
    }
}

/** 작업 목록의 작은 표시: 다 된 것(✓)은 채운 색, 주의(⚠)는 오류 색, 아직 안 한 것은 테두리만. */
@Composable
internal fun MarkChip(mark: JobMark) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = when (mark.tone) {
        MarkTone.DONE -> scheme.primaryContainer to scheme.onPrimaryContainer
        MarkTone.WARN -> scheme.errorContainer to scheme.onErrorContainer
        MarkTone.INFO -> Color.Transparent to scheme.onSurfaceVariant
    }
    val prefix = when (mark.tone) {
        MarkTone.DONE -> "✓ "
        MarkTone.WARN -> "⚠ "
        MarkTone.INFO -> ""
    }
    var showDetail by remember { mutableStateOf(false) }
    Surface(
        color = bg,
        contentColor = fg,
        shape = RoundedCornerShape(50),
        border = if (mark.tone == MarkTone.INFO) BorderStroke(1.dp, scheme.outlineVariant) else null,
        modifier = if (mark.detail != null) Modifier.clip(RoundedCornerShape(50)).clickable { showDetail = true } else Modifier,
    ) {
        // 자세한 설명(실패 까닭 등)이 있으면 눌러서 볼 수 있다는 뜻으로 ⓘ를 붙인다.
        val suffix = if (mark.detail != null) " ⓘ" else ""
        Text(prefix + mark.text + suffix, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
    if (showDetail && mark.detail != null) {
        AlertDialog(
            onDismissRequest = { showDetail = false },
            confirmButton = { TextButton(onClick = { showDetail = false }) { Text("닫기") } },
            title = { Text(mark.text) },
            text = { Text(mark.detail) },
        )
    }
}
