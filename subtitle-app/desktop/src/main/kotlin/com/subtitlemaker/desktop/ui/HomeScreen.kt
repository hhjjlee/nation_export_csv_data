package com.subtitlemaker.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.SegmentCount
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.BurnInQueue
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.pipeline.JobQueue
import com.subtitlemaker.app.pipeline.displayName
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.translate.TranslatorId
import com.subtitlemaker.app.ui.SUBTITLE_MODES
import com.subtitlemaker.desktop.AppContainer
import com.subtitlemaker.desktop.ffmpeg.Ffmpeg
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(app: AppContainer, onPickVideos: () -> List<File>, onOpen: (Long) -> Unit, onSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    val jobs by app.store.observeAll().collectAsState(emptyList())
    val counts by app.store.observeSegmentCounts().collectAsState(emptyMap())
    val settings by app.settings.settings.collectAsState()
    val burnRequests by app.burn.queue.requests.collectAsState()
    val burnProgress by app.burn.queue.progress.collectAsState()
    val made by app.burn.made.collectAsState()
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var mode by remember(settings.defaultMode) { mutableStateOf(settings.defaultMode) }
    var confirmDelete by remember { mutableStateOf<Set<Long>?>(null) }
    val ids = jobs.map { it.id }.toSet()
    selected = selected intersect ids

    val add: () -> Unit = {
        val files = onPickVideos()
        if (files.isNotEmpty()) scope.launch { app.addFiles(files).also { n -> if (n > 0) app.messages.tryEmit("동영상 ${n}개를 넣었어요.") } }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("자막 만들기", fontWeight = FontWeight.Bold) },
            actions = {
                Button(onClick = add) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(6.dp))
                    Text("동영상 추가")
                }
                IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "설정") }
            },
        )
        Column(Modifier.padding(horizontal = 20.dp)) {
            Warnings(app, settings.transcriber, settings.translator, onSettings)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("내보낼 자막:", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(8.dp))
                SUBTITLE_MODES.forEach { (m, label) ->
                    FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(label) }, modifier = Modifier.padding(end = 6.dp))
                }
                Spacer(Modifier.weight(1f))
                if (jobs.isNotEmpty()) {
                    Checkbox(checked = selected.isNotEmpty() && selected == ids, onCheckedChange = { selected = if (it) ids else emptySet() })
                    Text("모두 선택", style = MaterialTheme.typography.labelLarge)
                }
            }
            if (selected.isNotEmpty()) {
                BulkBar(
                    count = selected.size,
                    onSrt = { scope.saveAll(app, selected, jobs, mode) },
                    onBurn = {
                        scope.launch {
                            val done = jobs.filter { it.id in selected && it.stage == Stage.DONE && (counts[it.id]?.lines ?: 0) > 0 }
                            done.forEach { app.burn.add(it.id, mode) }
                            app.messages.tryEmit("자막 입힌 동영상 ${done.size}개를 맡겼어요. 하나씩 차례로 만들어요.")
                        }
                    },
                    onRetry = { scope.launch { selected.forEach { app.runner.retry(it) } } },
                    onDelete = { confirmDelete = selected },
                    onClear = { selected = emptySet() },
                )
            }
        }
        if (jobs.isEmpty()) {
            EmptyState(add)
        } else {
            LazyColumn(contentPadding = PaddingValues(20.dp, 8.dp, 20.dp, 80.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(jobs, key = { it.id }) { job ->
                    val audioShort = remember(job.id, job.stage, job.durationMs) {
                        job.stage == Stage.DONE && app.env.reports.load(job.id)?.short == true
                    }
                    JobCard(
                        job = job,
                        count = counts[job.id],
                        ahead = JobQueue.ahead(jobs, job.id),
                        burnText = BurnInQueue.stateOf(job.id, burnRequests, burnProgress),
                        madeVideo = made[job.id],
                        audioShort = audioShort,
                        checked = job.id in selected,
                        onCheck = { selected = if (it) selected + job.id else selected - job.id },
                        onOpen = { onOpen(job.id) },
                        onCancel = { scope.launch { app.runner.cancel(job.id) } },
                        onRetry = { scope.launch { app.runner.retry(job.id) } },
                        onSrt = { scope.saveAll(app, setOf(job.id), jobs, mode) },
                        onBurn = { scope.launch { if (!app.burn.add(job.id, mode)) app.messages.tryEmit("이미 맡겨 두었어요.") } },
                        onCancelBurn = { scope.launch { app.burn.cancel(job.id) } },
                        onRestart = { scope.launch { app.restart(job.id) } },
                        onDelete = { confirmDelete = setOf(job.id) },
                    )
                }
            }
        }
    }

    confirmDelete?.let { targets ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("작업 ${targets.size}개를 지울까요?") },
            text = { Text("목록과 편집 기록만 지워요. 원본 동영상과 저장한 SRT·자막 입힌 동영상은 그대로 남아요.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    scope.launch { targets.forEach { app.delete(it) } }
                }) { Text("지우기") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("취소") } },
        )
    }
}

private fun CoroutineScope.saveAll(app: AppContainer, ids: Set<Long>, jobs: List<Job>, mode: SubtitleMode) = launch {
    val targets = jobs.filter { it.id in ids && it.stage == Stage.DONE }
    var saved = 0
    var lastFile: File? = null
    for (job in targets) {
        try {
            lastFile = app.saveSrt(job.id, mode)
            saved++
        } catch (e: Exception) {
            app.messages.tryEmit("${job.displayName}: SRT를 저장하지 못했어요(${e.message})")
        }
    }
    when {
        saved == 1 -> app.messages.tryEmit("자막을 저장했어요: ${lastFile?.path}")
        saved > 1 -> app.messages.tryEmit("자막 ${saved}개를 저장했어요.")
        targets.isEmpty() -> app.messages.tryEmit("완성된 작업만 SRT로 저장할 수 있어요.")
    }
}

@Composable
private fun Warnings(app: AppContainer, transcriber: TranscriberId, translator: TranslatorId, onSettings: () -> Unit) {
    val needed = buildList {
        add(if (transcriber == TranscriberId.GROQ) ApiKeyType.GROQ else ApiKeyType.GEMINI)
        add(if (translator == TranslatorId.CLAUDE) ApiKeyType.CLAUDE else ApiKeyType.GEMINI)
    }.distinct()
    // 설정 화면에서 돌아올 때마다 다시 확인한다(이 화면이 새로 그려진다).
    val missing = remember { needed.filterNot { app.settings.hasKey(it) } }
    val ffmpegMissing = remember { app.tools() == null }
    if (ffmpegMissing) Notice(Ffmpeg.missingText(), null, null)
    if (missing.isNotEmpty()) {
        Notice("설정에서 ${missing.joinToString(", ") { it.displayName() }} API 키를 입력해 주세요. 키가 없으면 받아쓰기·번역을 할 수 없어요.", "설정 열기", onSettings)
    }
}

@Composable
private fun Notice(text: String, action: String?, onAction: (() -> Unit)?) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
            if (action != null && onAction != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun BulkBar(count: Int, onSrt: () -> Unit, onBurn: () -> Unit, onRetry: () -> Unit, onDelete: () -> Unit, onClear: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer), modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${count}개 선택", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onSrt) { Text("SRT 저장") }
            OutlinedButton(onClick = onBurn) { Text("자막 입힌 동영상") }
            OutlinedButton(onClick = onRetry) { Text("다시 시도") }
            OutlinedButton(onClick = onDelete) { Text("지우기") }
            TextButton(onClick = onClear) { Text("선택 해제") }
        }
    }
}

@Composable
private fun EmptyState(onAdd: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(40.dp), contentAlignment = Alignment.Center) {
        Card(
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.outlineVariant),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().height(260.dp),
        ) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("동영상 파일을 여기에 끌어다 놓으세요", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text("여러 개나 폴더째 넣어도 돼요. 하나씩 차례로 받아쓰고 한국어로 번역해요.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onAdd) { Text("동영상 고르기") }
            }
        }
    }
}

@Composable
private fun JobCard(
    job: Job,
    count: SegmentCount?,
    ahead: Int?,
    burnText: com.subtitlemaker.app.export.BurnInState?,
    madeVideo: File?,
    audioShort: Boolean,
    checked: Boolean,
    onCheck: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onSrt: () -> Unit,
    onBurn: () -> Unit,
    onCancelBurn: () -> Unit,
    onRestart: () -> Unit,
    onDelete: () -> Unit,
) {
    val lines = count?.lines ?: 0
    val failed = job.stage == Stage.FAILED
    var menu by remember { mutableStateOf(false) }
    Card(
        colors = CardDefaults.cardColors(containerColor = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = checked, onCheckedChange = onCheck)
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(job.displayName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    StageText.status(job, ahead, lines, burnText),
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                StageText.detail(job)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                if (audioShort) {
                    Text(
                        "⚠ 소리가 영상보다 짧아요 — 편집·싱크를 열면 자세히 볼 수 있어요.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (StageText.isRunning(job)) LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                if (burnText?.running == true) LinearProgressIndicator(progress = { burnText.progress }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                when (job.stage) {
                    Stage.QUEUED, Stage.COPYING, Stage.EXTRACTING, Stage.TRANSCRIBING, Stage.TRANSLATING -> OutlinedButton(onClick = onCancel) { Text("멈추기") }
                    Stage.FAILED, Stage.CANCELLED -> Button(onClick = onRetry) { Text("다시 시도") }
                    Stage.DONE -> {
                        Button(onClick = onOpen) { Text("편집·싱크") }
                        OutlinedButton(onClick = onSrt) { Text("SRT 저장") }
                        if (burnText != null) OutlinedButton(onClick = onCancelBurn) { Text("만들기 취소") } else OutlinedButton(onClick = onBurn) { Text("자막 입힌 동영상") }
                        if (madeVideo != null) TextButton(onClick = { openFile(madeVideo) }) { Text("재생") }
                    }
                }
                if (StageText.canEdit(job, lines)) TextButton(onClick = onOpen) { Text("편집") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "더 보기") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("원본 폴더 열기") }, onClick = { menu = false; openFolderOf(File(job.sourceUri)) })
                        if (job.stage == Stage.DONE || job.stage == Stage.FAILED) {
                            DropdownMenuItem(text = { Text("처음부터 다시 만들기") }, onClick = { menu = false; onRestart() })
                        }
                        DropdownMenuItem(text = { Text("지우기") }, onClick = { menu = false; onDelete() })
                    }
                }
            }
        }
    }
}
