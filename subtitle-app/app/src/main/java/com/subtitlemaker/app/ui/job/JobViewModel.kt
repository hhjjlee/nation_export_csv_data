package com.subtitlemaker.app.ui.job

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.subtitlemaker.app.App
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.pipeline.JobQueue
import com.subtitlemaker.app.pipeline.JobScheduler
import com.subtitlemaker.app.settings.AppSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class JobViewModel(private val app: App, val jobId: Long) : ViewModel() {
    val job: StateFlow<Job?> = app.store.observe(jobId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val settings: StateFlow<AppSettings> = app.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    /** 이 작업이 시작하기 전에 끝나야 할 작업 수(설정한 수만큼 함께 처리). 처리 대상이 아니면 null. */
    val ahead: StateFlow<Int?> = combine(app.store.observeAll(), app.settings.settings) { jobs, s ->
        JobQueue.ahead(jobs, jobId, JobQueue.limit(s.parallelJobs, s.transcriber))
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 대기열 처리기는 작업 상태를 보고 이 작업만 멈추고 다음 작업으로 넘어간다. */
    fun cancel() {
        JobScheduler.cancelLegacy(app, jobId)
        viewModelScope.launch {
            app.store.update(jobId) { if (it.stage in JobQueue.ACTIVE) it.copy(stage = Stage.CANCELLED) else it }
        }
    }

    fun retry() {
        viewModelScope.launch {
            app.store.update(jobId) { it.copy(stage = Stage.QUEUED, progress = 0f, errorKind = null, errorMessage = null) }
            JobScheduler.kick(app)
        }
    }
}
