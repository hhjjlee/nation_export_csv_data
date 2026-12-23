package com.subtitlemaker.app.ui.tools

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.subtitlemaker.app.app
import com.subtitlemaker.app.convert.ConvertDetail
import com.subtitlemaker.app.convert.ConvertKind
import com.subtitlemaker.app.convert.ConvertNotifications
import com.subtitlemaker.app.convert.ConvertQueue
import com.subtitlemaker.app.convert.ConvertTask
import com.subtitlemaker.app.convert.VideoContainer

/** 지금 하는 변환의 진행 막대와 자세한 줄들(단계·구간·속도·지난/남은/전체 시간·크기). */
@Composable
fun ConvertProgressLines(progress: Float, detail: ConvertDetail?) {
    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
    Text(
        "${(progress * 100).toInt()}%" + (detail?.remainingMs?.let { " · 남은 시간 약 ${com.subtitlemaker.app.convert.ConvertText.duration(it)}" } ?: ""),
        style = MaterialTheme.typography.labelLarge,
    )
    val lines = detail?.lines() ?: listOf("준비 중(인코더가 대답하지 않으면 45초 뒤 다른 방식으로 넘어가요)")
    lines.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

/** 첫 화면 위쪽: 변환·업스케일이 돌고 있으면 진행 상태를 보여 준다. 누르면 도구 화면으로. */
@Composable
fun ConvertBanner(onOpen: () -> Unit) {
    val queue = LocalContext.current.app.converts
    val tasks by queue.tasks.collectAsStateWithLifecycle()
    val progress by queue.progress.collectAsStateWithLifecycle()
    val detail by queue.detail.collectAsStateWithLifecycle()
    if (tasks.isEmpty()) return
    val running = tasks.filter { it.id in progress }
    val shown = running.ifEmpty { tasks.take(1) }
    val waiting = tasks.size - running.size
    Card(onClick = onOpen, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (running.size > 1 || waiting > 0) {
                Text(
                    (if (running.size > 1) "${running.size}개를 함께 변환하는 중" else "변환 중") + if (waiting > 0 && running.isNotEmpty()) " · 대기 ${waiting}개" else "",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            shown.forEach { t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ConvertNotifications.title(t), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { queue.cancel(t.id) }) { Text("취소") }
                }
                val p = progress[t.id]
                if (p != null) ConvertProgressLines(p, detail[t.id]) else Text("기다리는 중", style = MaterialTheme.typography.labelSmall)
            }
            Text("눌러서 도구 화면 열기", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** 다른 앱(동영상 플레이어·갤러리·파일 관리자)에서 "화질 키우기"로 보낸 동영상: 크기를 고르면 대기열에 넣는다. */
@Composable
fun UpscaleShareDialog(videos: List<Pair<Uri, String>>, onDone: (started: Boolean) -> Unit) {
    val context = LocalContext.current
    var target by rememberSaveable { mutableStateOf(1080) }
    AlertDialog(
        onDismissRequest = { onDone(false) },
        title = { Text("화질 키우기 (업스케일)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (videos.size == 1) videos.first().second else "동영상 ${videos.size}개", maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1080, 1440, 2160).forEach { t ->
                        FilterChip(selected = target == t, onClick = { target = t }, label = { Text(if (t == 2160) "4K" else "${t}p") })
                    }
                }
                Text(
                    "Lanczos로 키우고 윤곽을 또렷하게 해요(AI 복원은 아니에요). 앱을 닫아도 계속하고, 진행 상태는 첫 화면·도구 화면·알림에서 볼 수 있어요. 결과는 Movies/SubtitleApp에 MP4로 저장해요.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val queue = context.app.converts
                queue.enqueueAll(videos.map { (uri, name) ->
                    ConvertTask(ConvertQueue.newId(), ConvertKind.UPSCALE, uri.toString(), name, container = VideoContainer.MP4, fast = true, upscale = target)
                })
                onDone(true)
            }) { Text("시작") }
        },
        dismissButton = { TextButton(onClick = { onDone(false) }) { Text("취소") } },
    )
}
