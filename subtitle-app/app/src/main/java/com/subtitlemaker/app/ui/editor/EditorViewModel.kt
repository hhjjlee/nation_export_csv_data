package com.subtitlemaker.app.ui.editor

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.subtitlemaker.app.App
import com.subtitlemaker.app.audio.PcmCache
import com.subtitlemaker.app.pipeline.AndroidPipelineEnv
import com.subtitlemaker.app.pipeline.JobRestart
import com.subtitlemaker.app.pipeline.JobScheduler
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.export.BurnInExporter
import com.subtitlemaker.app.export.SrtExporter
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SegmentEdits
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.TokenUsage
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.translate.Pricing
import com.subtitlemaker.app.translate.TranslatorId
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class EditorViewModel(private val app: App, val jobId: Long) : ViewModel() {
    val job: StateFlow<Job?> = app.store.observe(jobId).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val segments: StateFlow<List<Segment>> = app.store.observeSegments(jobId).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val settings: StateFlow<AppSettings> = app.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    /** null이면 설정의 기본 모드를 쓴다. */
    val mode = MutableStateFlow<SubtitleMode?>(null)
    val burnInProgress = MutableStateFlow<Float?>(null)
    val message = MutableStateFlow<String?>(null)

    private val editLock = Mutex()
    private var burnJob: kotlinx.coroutines.Job? = null

    /** 동영상 사본이 있으면 사본, 없으면(사본 정리) 원본 Uri. */
    fun videoUri(j: Job): Uri = j.videoPath?.let(::File)?.takeIf { it.isFile }?.let(Uri::fromFile) ?: Uri.parse(j.sourceUri)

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
                "SRT 파일을 저장했어요."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "SRT 파일을 저장하지 못했어요: ${e.message}"
            }
        }
    }

    fun burnIn(mode: SubtitleMode) {
        val j = job.value ?: return
        if (burnJob?.isActive == true) return
        burnJob = viewModelScope.launch {
            burnInProgress.value = 0f
            try {
                BurnInExporter(app).export(videoUri(j), app.store.segments(jobId), mode, j.displayName) { p -> burnInProgress.value = p }
                message.value = "갤러리의 Movies/SubtitleApp 폴더에 저장했어요."
            } catch (e: CancellationException) {
                message.value = "동영상 만들기를 취소했어요."
                throw e
            } catch (e: Exception) {
                message.value = e.message ?: "동영상을 만들지 못했어요."
            } finally {
                burnInProgress.value = null
            }
        }
    }

    /** 자막을 처음부터 다시 만든다: 소리 추출부터 다시 하고 지금 자막은 지운다. 화면은 진행 화면으로 바뀐다. */
    fun restart() {
        viewModelScope.launch {
            JobScheduler.cancel(app, jobId)
            withContext(Dispatchers.IO) { PcmCache.clear(AndroidPipelineEnv.pcmFile(app, jobId)) }
            JobRestart.restart(app.store, jobId)
            JobScheduler.enqueue(app, jobId)
        }
    }

    fun cancelBurnIn() {
        burnJob?.cancel()
    }
}
