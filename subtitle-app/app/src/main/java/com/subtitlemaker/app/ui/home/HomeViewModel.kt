package com.subtitlemaker.app.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.subtitlemaker.app.App
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.pipeline.AndroidPipelineEnv
import com.subtitlemaker.app.pipeline.JobScheduler
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.share.JobStarter
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.translate.TranslatorId
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel(private val app: App) : ViewModel() {
    val jobs: StateFlow<List<Job>> = app.store.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 지금 고른 엔진에 필요한데 아직 없는 키(첫 번째). */
    val missingKey: StateFlow<ApiKeyType?> = app.settings.settings
        .map { s -> requiredKeys(s).firstOrNull { app.settings.apiKey(it) == null } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun start(uri: Uri, onStarted: (Long) -> Unit) {
        viewModelScope.launch { onStarted(JobStarter.start(app, uri, null)) }
    }

    fun delete(job: Job) {
        viewModelScope.launch {
            JobScheduler.cancel(app, job.id)
            app.store.delete(job.id)
            AndroidPipelineEnv.deleteJobFiles(app, job.id)
        }
    }

    companion object {
        fun requiredKeys(s: AppSettings): List<ApiKeyType> = buildList {
            when (s.transcriber) {
                TranscriberId.GEMINI -> add(ApiKeyType.GEMINI)
                TranscriberId.GROQ -> add(ApiKeyType.GROQ)
                TranscriberId.LOCAL -> {}
            }
            when (s.translator) {
                TranslatorId.GEMINI -> add(ApiKeyType.GEMINI)
                TranslatorId.CLAUDE -> add(ApiKeyType.CLAUDE)
            }
        }.distinct()
    }
}
