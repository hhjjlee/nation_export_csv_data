package com.subtitlemaker.app.ui.editor

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.subtitlemaker.app.App
import com.subtitlemaker.app.audio.AudioReport
import com.subtitlemaker.app.audio.AudioReports
import com.subtitlemaker.app.audio.PcmCache
import com.subtitlemaker.app.pipeline.AndroidPipelineEnv
import com.subtitlemaker.app.pipeline.JobRestart
import com.subtitlemaker.app.pipeline.JobScheduler
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.export.BurnInQueue
import com.subtitlemaker.app.export.BurnInScheduler
import com.subtitlemaker.app.export.BurnInState
import com.subtitlemaker.app.export.SrtExporter
import com.subtitlemaker.app.export.videoUri
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SegmentEdits
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.TokenUsage
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.translate.Pricing
import com.subtitlemaker.app.translate.TranslatorId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class EditorViewModel(private val app: App, val jobId: Long) : ViewModel() {
    val job: StateFlow<Job?> = app.store.observe(jobId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val segments: StateFlow<List<Segment>> = app.store.observeSegments(jobId).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val settings: StateFlow<AppSettings> = app.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    /** 소리 추출 기록. 소리를 새로 꺼낼 때마다(길이·단계가 바뀔 때) 다시 읽는다. */
    val audioReport: StateFlow<AudioReport?> = job.map { it?.durationMs to it?.stage }.distinctUntilChanged()
        .map { withContext(Dispatchers.IO) { AudioReports.load(app, jobId) } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** null이면 설정의 기본 모드를 쓴다. */
    val mode = MutableStateFlow<SubtitleMode?>(null)
    val message = MutableStateFlow<String?>(null)

    /** 이 작업의 자막 입힌 동영상 만들기 상태(백그라운드 대기열). 맡기지 않았으면 null. */
    val burnState: StateFlow<BurnInState?> = combine(app.burnIns.requests, app.burnIns.progress) { requests, progress ->
        BurnInQueue.stateOf(jobId, requests, progress)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val editLock = Mutex()

    init {
        // 다 만들었거나 실패했을 때, 이 화면이 열려 있으면 바로 알려 준다(닫혀 있으면 알림으로 알린다).
        viewModelScope.launch {
            app.burnIns.events.filter { it.jobId == jobId }.collect { message.value = it.message }
        }
    }

    /** 동영상 사본이 있으면 사본, 없으면(사본 정리) 원본 Uri. */
    fun videoUri(j: Job): Uri = j.videoUri()

    fun costText(j: Job, s: AppSettings): String {
        val usage = TokenUsage(j.inputTokens, j.outputTokens)
        val tokens = "토큰 입력 ${usage.input} · 출력 ${usage.output}"
        val usd = if (s.translator == TranslatorId.CLAUDE) Pricing.claudeUsd(s.claudeModel, usage) else null
        return if (usd != null) "$tokens · ≈ $" + String.format(java.util.Locale.US, "%.2f", usd) else tokens
    }

    private fun edit(f: (List<Segment>) -> List<Segment>) {
        viewModelScope.launch {
            editLock.withLock { app.store.replaceSegments(jobId, f(app.store.segments(jobId))) }
        }
    }

    fun shift(deltaMs: Long) = edit { SegmentEdits.shiftAll(it, deltaMs) }

    fun update(index: Int, startMs: Long, endMs: Long, source: String, korean: String?) =
        edit { SegmentEdits.update(it, index, startMs, endMs, source, korean) }

    fun delete(index: Int) = edit { SegmentEdits.delete(it, index) }

    fun saveSrt(uri: Uri, mode: SubtitleMode) {
        viewModelScope.launch {
            message.value = try {
                SrtExporter(app).write(uri, app.store.segments(jobId), mode)
                app.outputs.srtSaved(jobId)
                "SRT 파일을 저장했어요."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "SRT 파일을 저장하지 못했어요: ${e.message}"
            }
        }
    }

    /** 자막 입힌 동영상 만들기를 백그라운드 대기열에 맡긴다. 화면을 나가거나 앱을 닫아도 계속 만든다. */
    fun burnIn(mode: SubtitleMode) {
        viewModelScope.launch {
            if (!app.burnIns.add(jobId, mode)) {
                message.value = "이 동영상은 이미 만들고 있어요."
                return@launch
            }
            BurnInScheduler.kick(app)
            val ahead = app.burnIns.ahead(jobId) ?: 0
            message.value = if (ahead > 0) {
                "자막 입힌 동영상 만들기를 맡겼어요. 앞의 ${ahead}개를 만든 뒤 시작해요. 앱을 나가도 계속 만들어요."
            } else {
                "자막 입힌 동영상을 만들기 시작했어요. 다른 화면으로 가거나 앱을 나가도 계속 만들어요."
            }
        }
    }

    /** 자막을 처음부터 다시 만든다: 소리 추출부터 다시 하고 지금 자막은 지운다. 화면은 진행 화면으로 바뀐다. */
    fun restart() {
        viewModelScope.launch {
            JobScheduler.cancelLegacy(app, jobId)
            // 이 작업으로 맡겨 둔 자막 입힌 동영상은 지워질 자막으로 만들게 되므로 뺀다.
            app.burnIns.remove(jobId)
            // 예전 자막으로 저장한 파일 기록은 새 자막과 맞지 않는다.
            app.outputs.forget(jobId)
            withContext(Dispatchers.IO) {
                PcmCache.clear(AndroidPipelineEnv.pcmFile(app, jobId))
                AudioReports.delete(app, jobId)
            }
            JobRestart.restart(app.store, jobId)
            JobScheduler.kick(app)
        }
    }

    fun cancelBurnIn() {
        viewModelScope.launch { app.burnIns.remove(jobId) }
    }
}
