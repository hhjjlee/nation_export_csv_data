package com.subtitlemaker.app.ui.job

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.subtitlemaker.app.App
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.pipeline.JobScheduler
import com.subtitlemaker.app.settings.AppSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class JobViewModel(private val app: App, val jobId: Long) : ViewModel() {
    val job: StateFlow<Job?> = app.store.observe(jobId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val settings: StateFlow<AppSettings> = app.settings.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    fun cancel() {
        JobScheduler.cancel(app, jobId)
        viewModelScope.launch {
            app.store.update(jobId) { if (it.stage in ACTIVE) it.copy(stage = Stage.CANCELLED) else it }
        }
    }

    fun retry() {
        viewModelScope.launch {
            app.store.update(jobId) { it.copy(stage = Stage.QUEUED, progress = 0f, errorKind = null, errorMessage = null) }
            JobScheduler.enqueue(app, jobId)
        }
    }

    companion object {
        val ACTIVE = setOf(Stage.QUEUED, Stage.COPYING, Stage.EXTRACTING, Stage.TRANSCRIBING, Stage.TRANSLATING)
    }
}
