@file:OptIn(ExperimentalMaterial3Api::class)

package com.subtitlemaker.app.ui.job

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.subtitlemaker.app.pipeline.JobQueue
import com.subtitlemaker.app.BuildConfig
import com.subtitlemaker.app.data.ErrorKind
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.translate.TranslatorId
import com.subtitlemaker.app.ui.billingEngineOf
import com.subtitlemaker.app.ui.messageKo
import com.subtitlemaker.app.ui.showsDetail

private enum class StepState { DONE, ACTIVE, PENDING, SKIPPED }

@Composable
fun ProgressScreen(vm: JobViewModel, job: Job, onBack: () -> Unit, onOpenSettings: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val ahead by vm.ahead.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(job.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Step("동영상 복사", copyState(job), job)
            Step("소리 추출", extractState(job), job)
            Step(
                "받아쓰기" + if (job.chunkCount > 0) " (${job.chunksDone}/${job.chunkCount})" else "",
                transcribeState(job),
                job,
            )
            Step("한국어 번역", translateState(job), job)

            Text(engineLine(settings), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            job.language?.let {
                Text("감지된 언어: $it", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            when (job.stage) {
                Stage.QUEUED -> {
                    Text("${JobQueue.waitingText(ahead)}. 인터넷에 연결되어 있어야 해요.", style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = vm::cancel) { Text("취소") }
                }
                Stage.COPYING, Stage.EXTRACTING, Stage.TRANSCRIBING, Stage.TRANSLATING -> {
                    val waitingCopy = job.stage == Stage.COPYING && (ahead ?: 0) > 0
                    Text(
                        if (waitingCopy) {
                            "차례를 기다리는 동안 동영상을 미리 복사해 두고 있어요. ${JobQueue.waitingText(ahead)}."
                        } else {
                            "앱을 닫아도 알림창에서 진행 상황을 볼 수 있어요."
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(onClick = vm::cancel) { Text("취소") }
                }
                Stage.FAILED -> FailureCard(job, onRetry = vm::retry, onOpenSettings = onOpenSettings)
                Stage.CANCELLED -> {
                    Text("취소했어요. 끝난 부분은 남아 있어서 이어서 할 수 있어요.", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = vm::retry) { Text("이어서 하기") }
                }
                Stage.DONE -> {}
            }
        }
    }
}

@Composable
private fun FailureCard(job: Job, onRetry: () -> Unit, onOpenSettings: () -> Unit) {
    val kind = job.errorKind ?: ErrorKind.UNKNOWN
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                kind.messageKo(
                    when (kind) {
                        ErrorKind.MISSING_KEY -> job.errorMessage
                        ErrorKind.BILLING -> billingEngineOf(job.errorMessage)
                        else -> null
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            // 알 수 없는 오류·모델 오류·소리 오류는 자세한 설명(대신 쓸 모델, 찾은 트랙 등)도 보여 준다.
            val detail = job.errorMessage
            if (kind.showsDetail() && !detail.isNullOrBlank()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            Text(
                "끝난 부분은 남아 있어서 다시 시도하면 이어서 해요.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            // 화면 캡처만 보고도 어느 버전에서 난 오류인지 알 수 있게.
            Text(
                "앱 버전 ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onRetry) { Text("다시 시도") }
                OutlinedButton(onClick = onOpenSettings) { Text("설정 열기") }
            }
        }
    }
}

@Composable
private fun Step(label: String, state: StepState, job: Job) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when (state) {
                StepState.DONE -> Icon(Icons.Filled.CheckCircle, contentDescription = "완료", tint = MaterialTheme.colorScheme.primary)
                StepState.ACTIVE -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                StepState.PENDING, StepState.SKIPPED -> Spacer(Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                label + if (state == StepState.SKIPPED) " — 한국어라서 건너뜀" else "",
                style = MaterialTheme.typography.titleMedium,
                color = if (state == StepState.PENDING) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
        }
        if (state == StepState.ACTIVE) {
            LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth().padding(start = 36.dp, top = 8.dp))
        }
    }
}

private fun copyState(j: Job) = when {
    j.stage == Stage.COPYING -> StepState.ACTIVE
    j.videoPath != null -> StepState.DONE
    else -> StepState.PENDING
}

private fun extractState(j: Job) = when {
    j.stage == Stage.EXTRACTING -> StepState.ACTIVE
    j.durationMs > 0 -> StepState.DONE
    else -> StepState.PENDING
}

private fun transcribeState(j: Job) = when {
    j.stage == Stage.TRANSCRIBING -> StepState.ACTIVE
    j.chunkCount > 0 && j.chunksDone >= j.chunkCount -> StepState.DONE
    else -> StepState.PENDING
}

private fun translateState(j: Job) = when {
    j.stage == Stage.TRANSLATING -> StepState.ACTIVE
    j.stage == Stage.DONE && j.language == "ko" -> StepState.SKIPPED
    j.stage == Stage.DONE -> StepState.DONE
    else -> StepState.PENDING
}

private fun engineLine(s: AppSettings): String {
    val t = when (s.transcriber) {
        TranscriberId.GEMINI -> "Gemini (${s.geminiTranscribeModel})"
        TranscriberId.GROQ -> "Groq (${s.groqModel})"
        TranscriberId.LOCAL -> "폰 내 whisper (${s.localModel.name.lowercase()})"
    }
    val tr = when (s.translator) {
        TranslatorId.GEMINI -> "Gemini (${s.geminiTranslateModel})"
        TranslatorId.CLAUDE -> "Claude (${s.claudeModel})"
    }
    return "받아쓰기: $t\n번역: $tr"
}
