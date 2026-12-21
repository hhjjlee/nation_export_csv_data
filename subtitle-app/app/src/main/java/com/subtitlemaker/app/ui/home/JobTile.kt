@file:OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package com.subtitlemaker.app.ui.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.Icons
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
    /** 색 배지 하나(대기·진행 중·완성·실패·멈춤)와 그 옆 한 줄. */
    val badge: JobMark,
    val detail: String,
    /** 간결한 표시([JobMarks.compact]). */
    val marks: List<JobMark>,
    val burn: BurnInState?,
    val selecting: Boolean,
    val checked: Boolean,
    /** 이 작업에 든 API 금액(추정). 기록이 없으면 null. */
    val cost: String? = null,
)

/** 카드의 ⋮ 메뉴와 실패 카드의 "다시 시도". */
internal class TileActions(val onOpen: () -> Unit, val onRetry: () -> Unit, val onRemove: () -> Unit)

private fun retryable(job: Job) = job.stage == Stage.FAILED || job.stage == Stage.CANCELLED

/** 오른쪽 위 ⋮: 열기, (실패·멈춤이면) 다시 시도, 목록에서 지우기. */
@Composable
private fun TileMenu(job: Job, actions: TileActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Filled.MoreVert, contentDescription = "작업 메뉴")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("열기") }, onClick = { open = false; actions.onOpen() })
            if (retryable(job)) DropdownMenuItem(text = { Text("다시 시도") }, onClick = { open = false; actions.onRetry() })
            DropdownMenuItem(
                text = { Text("목록에서 지우기") },
                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                onClick = { open = false; actions.onRemove() },
            )
        }
    }
}

/** 상태 배지: 완성(채운 색), 실패·멈춤(오류 색), 진행 중(보조 색), 대기(테두리만). */
@Composable
internal fun StatusBadge(mark: JobMark, small: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = when {
        mark.tone == MarkTone.DONE -> scheme.primary to scheme.onPrimary
        mark.tone == MarkTone.WARN -> scheme.error to scheme.onError
        mark.text == "대기" -> Color.Transparent to scheme.onSurfaceVariant
        else -> scheme.tertiaryContainer to scheme.onTertiaryContainer
    }
    Surface(
        color = bg,
        contentColor = fg,
        shape = RoundedCornerShape(4.dp),
        border = if (bg == Color.Transparent) BorderStroke(1.dp, scheme.outline) else null,
    ) {
        Text(
            mark.text,
            style = if (small) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

/** 배지 + 한 줄 설명. */
@Composable
private fun BadgeLine(info: TileInfo, small: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusBadge(info.badge, small)
        Spacer(Modifier.width(6.dp))
        Text(
            info.detail,
            style = if (small) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
            color = if (info.badge.tone == MarkTone.WARN) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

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
internal fun JobListRow(info: TileInfo, thumbnails: Thumbnails, actions: TileActions, onClick: () -> Unit, onLongClick: () -> Unit, onThumb: () -> Unit) {
    val job = info.job
    Card(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick), colors = cardColors(info.checked)) {
        Row(Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
            if (info.selecting) {
                Checkbox(checked = info.checked, onCheckedChange = { onClick() })
                Spacer(Modifier.width(4.dp))
            }
            JobThumb(info, thumbnails, Modifier.size(width = 104.dp, height = 60.dp), onTap = { if (info.selecting) onClick() else onThumb() })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(job.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                BadgeLine(info, small = false)
                if (info.marks.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        info.marks.forEach { MiniMark(it) }
                    }
                }
                info.cost?.let {
                    Spacer(Modifier.height(2.dp))
                    Text("API 금액 ≈ $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (job.stage in WORKING) {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth())
                }
                if (retryable(job) && !info.selecting) {
                    FilledTonalButton(
                        onClick = actions.onRetry,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.padding(top = 6.dp).height(32.dp),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("다시 시도", style = MaterialTheme.typography.labelMedium)
                    }
                }
                BurnLine(info.burn)
            }
            if (!info.selecting) TileMenu(job, actions)
        }
    }
}

/** 간결한 표시 하나: ✓ SRT 저장함 / ⚠ 영상 만들기 실패 ⓘ(누르면 까닭) / 원본 지움. */
@Composable
internal fun MiniMark(mark: JobMark) {
    var showDetail by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val (prefix, color) = when (mark.tone) {
        MarkTone.DONE -> "✓ " to scheme.primary
        MarkTone.WARN -> "⚠ " to scheme.error
        MarkTone.INFO -> "· " to scheme.onSurfaceVariant
    }
    Text(
        prefix + mark.text + if (mark.detail != null) " ⓘ" else "",
        style = MaterialTheme.typography.labelMedium,
        color = color,
        modifier = if (mark.detail != null) Modifier.clickable { showDetail = true } else Modifier,
    )
    if (showDetail && mark.detail != null) {
        AlertDialog(
            onDismissRequest = { showDetail = false },
            confirmButton = { TextButton(onClick = { showDetail = false }) { Text("닫기") } },
            title = { Text(mark.text) },
            text = { Text(mark.detail) },
        )
    }
}

/** 격자 보기: 16:9 썸네일 + 이름 2줄 + 상태 1줄 + 표시를 한 줄로. */
@Composable
internal fun JobGridTile(
    info: TileInfo,
    thumbnails: Thumbnails,
    compact: Boolean,
    actions: TileActions,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onThumb: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick), colors = cardColors(info.checked)) {
        Box {
            JobThumb(info, thumbnails, Modifier.fillMaxWidth().aspectRatio(16f / 9f), onTap = { if (info.selecting) onClick() else onThumb() })
            if (info.selecting) Checkbox(checked = info.checked, onCheckedChange = { onClick() }, modifier = Modifier.align(Alignment.TopStart))
            Box(Modifier.align(Alignment.TopStart).padding(4.dp)) { if (!info.selecting) StatusBadge(info.badge, small = true) }
            if (!info.selecting) {
                Box(Modifier.align(Alignment.TopEnd).background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(50))) {
                    CompositionLocalProvider(LocalContentColor provides Color.White) { TileMenu(info.job, actions) }
                }
            }
        }
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                info.job.displayName,
                style = if (compact) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                info.detail,
                style = MaterialTheme.typography.labelSmall,
                color = if (info.badge.tone == MarkTone.WARN) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
