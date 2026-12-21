package com.subtitlemaker.app.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import com.subtitlemaker.app.ui.HomeView
import com.subtitlemaker.app.ui.JobFilter
import com.subtitlemaker.app.ui.JobSort
import androidx.lifecycle.viewModelScope
import com.subtitlemaker.app.App
import com.subtitlemaker.app.audio.AudioReports
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.SegmentCount
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.BurnInRequest
import com.subtitlemaker.app.export.BurnInScheduler
import com.subtitlemaker.app.export.BurnedVideos
import com.subtitlemaker.app.export.JobOutput
import com.subtitlemaker.app.export.SrtExporter
import com.subtitlemaker.app.export.SrtFileName
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.pipeline.AndroidPipelineEnv
import com.subtitlemaker.app.pipeline.JobScheduler
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.share.JobStarter
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.translate.TranslatorId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 완성된 작업의 파일 상태: 자막 입힌 동영상이 갤러리에 아직 있는지(모르면 null), 소리가 일부만 나왔는지. */
data class JobFiles(val burnedExists: Boolean?, val audioShort: Boolean, val fileIncomplete: Boolean = false)

class HomeViewModel(private val app: App) : ViewModel() {
    val jobs: StateFlow<List<Job>> = app.store.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val settings: StateFlow<AppSettings> = app.settings.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())
    val burnIns: StateFlow<List<BurnInRequest>> = app.burnIns.requests
    val burnProgress: StateFlow<Pair<Long, Float>?> = app.burnIns.progress

    /** 작업마다 자막 파일을 저장했는지, 자막 입힌 동영상을 만들었는지(작업 목록 표시). */
    val outputs: StateFlow<Map<Long, JobOutput>> = app.outputs.all

    /** 작업별 API 금액(앱이 센 사용량 × 가격표). 원 표시. */
    val costs: StateFlow<Map<Long, String>> = kotlinx.coroutines.flow.combine(app.usage.records, app.usage.config) { records, config ->
        records.filter { it.jobId != null }.groupBy { it.jobId!! }.mapValues { (_, list) ->
            com.subtitlemaker.app.usage.Money.krw(config.krw(list.sumOf { com.subtitlemaker.app.usage.PriceBook.usd(it, config.prices) ?: 0.0 }))
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    val segmentCounts: StateFlow<Map<Long, SegmentCount>> = app.store.observeSegmentCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val recheck = MutableStateFlow(0)

    /** 완성된 작업의 파일 상태. 갤러리를 들여다봐야 해서 IO에서 읽고, 화면에 돌아올 때([recheckFiles]) 다시 본다. */
    val files: StateFlow<Map<Long, JobFiles>> = combine(
        app.store.observeAll().map { l -> l.filter { it.stage == Stage.DONE }.map { it.id to it.displayName } }.distinctUntilChanged(),
        app.outputs.all,
        recheck,
    ) { done, outs, _ ->
        done.associate { (id, name) ->
            val report = AudioReports.load(app, id)
            id to JobFiles(BurnedVideos.exists(app, outs[id], name), report?.short == true, report?.incompleteFile == true)
        }
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** 그사이 갤러리에서 자막 입힌 동영상을 지웠을 수 있다. */
    fun recheckFiles() = recheck.update { it + 1 }

    /** 지금 고른 엔진에 필요한데 아직 없는 키(첫 번째). */
    val missingKey: StateFlow<ApiKeyType?> = app.settings.settings
        .map { s -> requiredKeys(s).firstOrNull { app.settings.apiKey(it) == null } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 여러 개 고르기: 고른 작업 번호. 비어 있으면 고르는 중이 아니다. */
    val selected = MutableStateFlow<Set<Long>>(emptySet())
    val message = MutableStateFlow<String?>(null)

    /** 고른 동영상들로 작업을 만든다. 하나면 바로 열고, 여러 개면 맡긴 순서대로 (설정한 수만큼 함께) 처리한다고 알린다. */
    fun startAll(uris: List<Uri>, onSingle: (Long) -> Unit) {
        viewModelScope.launch {
            val ids = JobStarter.startAll(app, uris.distinct().map { it to null })
            when {
                ids.size == 1 -> onSingle(ids.first())
                ids.size > 1 -> message.value = "동영상 ${ids.size}개를 맡겼어요. 설정한 수만큼 함께 자막을 만들어요."
            }
        }
    }

    /** 밝은 화면이면 어둡게, 어두운 화면이면 밝게. [systemDark]는 폰이 지금 다크 모드인지. */
    fun toggleTheme(systemDark: Boolean) {
        viewModelScope.launch { app.settings.update { it.copy(theme = it.theme.toggled(systemDark)) } }
    }

    val filter = MutableStateFlow(JobFilter.ALL)

    /** 자막 입힌 영상이 있는 것만 보기(정렬 메뉴 안의 거르기). */
    val burnedOnly = MutableStateFlow(false)

    /** 목록에서 지웠지만 "되돌리기"를 기다리는 작업. 화면에서는 이미 빠진다. */
    val hidden = MutableStateFlow<Set<Long>>(emptySet())

    /** 되돌리기 안내를 띄울 것: (지운 수, 매번 다른 번호). */
    val undoOffer = MutableStateFlow<Pair<Int, Long>?>(null)
    private var pendingIds: Set<Long> = emptySet()
    private var pendingTimer: kotlinx.coroutines.Job? = null

    /**
     * 목록에서만 지운다(앱 안의 기록·자막·사본·캐시). 원본 동영상, 갤러리의 자막 입힌 동영상, 저장한 SRT 파일은 그대로 둔다.
     * 바로 지우지 않고 잠깐 기다려 "되돌리기"를 누를 수 있게 한다.
     */
    fun removeFromList(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        commitPendingRemoval()
        pendingIds = ids.toSet()
        hidden.update { it + ids }
        selected.update { it - ids.toSet() }
        undoOffer.value = ids.size to System.nanoTime()
        pendingTimer = viewModelScope.launch {
            kotlinx.coroutines.delay(UNDO_WINDOW_MS)
            commitPendingRemoval()
        }
    }

    fun undoRemoval() {
        pendingTimer?.cancel()
        val ids = pendingIds
        pendingIds = emptySet()
        hidden.update { it - ids }
        undoOffer.value = null
    }

    /** 기다리던 것을 지금 지운다(안내가 닫히거나 다른 것을 지울 때). */
    fun commitPendingRemoval() {
        pendingTimer?.cancel()
        pendingTimer = null
        undoOffer.value = null
        val ids = pendingIds
        if (ids.isEmpty()) return
        pendingIds = emptySet()
        val targets = jobs.value.filter { it.id in ids }
        // 화면을 떠나도 끝까지 지우도록 화면 수명과 상관없는 곳에서 한다.
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            targets.forEach { remove(it) }
            hidden.update { it - ids }
        }
    }

    override fun onCleared() {
        commitPendingRemoval()
        super.onCleared()
    }

    val renameFlow = com.subtitlemaker.app.ui.RenameFlow(app, viewModelScope) { message.value = it }

    /** 고른 작업들([ordered]: 화면에 보이는 순서)의 이름을 [rule]대로 바꾼다. [originals]: 원본 동영상 파일 이름도. */
    fun renameSelected(ordered: List<Job>, rule: com.subtitlemaker.app.export.RenameRule, originals: Boolean) {
        clearSelection()
        renameFlow.start(ordered, com.subtitlemaker.app.export.BatchRename.apply(ordered.map { it.displayName }, rule), originals)
    }

    /** 실패·멈춘 작업 하나를 다시 맡긴다. */
    fun retry(job: Job) {
        viewModelScope.launch {
            app.store.update(job.id) { it.copy(stage = Stage.QUEUED, progress = 0f, errorKind = null, errorMessage = null) }
            JobScheduler.kick(app)
            message.value = "다시 맡겼어요."
        }
    }

    /** 맨 위 메뉴의 "목록 정리". */
    fun cleanup(kind: com.subtitlemaker.app.ui.Cleanup) =
        removeFromList(com.subtitlemaker.app.ui.JobListing.cleanupTargets(jobs.value.filter { it.id !in hidden.value }, kind).map { it.id })
    val thumbnails get() = app.thumbnails

    fun setHomeView(v: HomeView) {
        viewModelScope.launch { app.settings.update { it.copy(homeView = v) } }
    }

    fun dismissTip() {
        viewModelScope.launch { app.settings.update { it.copy(homeTipSeen = true) } }
    }

    fun setHomeSort(s: JobSort) {
        viewModelScope.launch { app.settings.update { it.copy(homeSort = s) } }
    }

    val deleteFlow = com.subtitlemaker.app.ui.OriginalDeleteFlow(app, viewModelScope) { message.value = it }
    private var autoDeleteTried = false

    fun deleteOriginalsSelected() {
        deleteFlow.start(chosen().map { it.id })
        clearSelection()
    }

    /** 앱을 열 때 한 번: 자동 지우기로 모아 둔 원본이 있으면 지운다(취소하면 다음에 앱을 열 때 다시 묻는다). */
    fun runPendingDeletes() {
        if (autoDeleteTried) return
        val ids = app.pendingDeletes.ids.value
        if (ids.isEmpty()) return
        autoDeleteTried = true
        deleteFlow.start(ids, auto = true)
    }

    fun setPinnedSources(pinned: List<String>) {
        viewModelScope.launch { app.settings.update { it.copy(pinnedSources = pinned) } }
    }

    fun setAddedApps(added: List<String>, pinned: List<String>) {
        viewModelScope.launch { app.settings.update { it.copy(addedApps = added, pinnedSources = pinned) } }
    }

    /** 동영상을 가져온 곳을 기억해 다음에 목록 맨 앞에 둔다. */
    fun rememberSource(key: String) {
        viewModelScope.launch { app.settings.update { it.copy(videoSource = key) } }
    }

    fun toggle(id: Long) = selected.update { if (id in it) it - id else it + id }

    fun selectAll() {
        selected.value = jobs.value.map { it.id }.toSet()
    }

    fun clearSelection() {
        selected.value = emptySet()
    }

    private fun chosen(): List<Job> = selected.value.let { ids -> jobs.value.filter { it.id in ids } }

    /** 고른 것 중 실패·취소한 작업을 다시 대기열에 넣는다. */
    fun retrySelected() {
        val all = chosen()
        val targets = BatchSelection.retryable(all)
        clearSelection()
        viewModelScope.launch {
            targets.forEach { j ->
                app.store.update(j.id) { it.copy(stage = Stage.QUEUED, progress = 0f, errorKind = null, errorMessage = null) }
            }
            if (targets.isNotEmpty()) JobScheduler.kick(app)
            message.value = if (targets.isEmpty()) {
                "다시 시도할 작업이 없어요. 실패했거나 취소한 작업만 다시 시도할 수 있어요."
            } else {
                "${targets.size}개를 다시 맡겼어요. 설정한 수만큼 함께 처리해요." + BatchSelection.skippedNote(all.size, targets.size, "실패·취소가 아닌")
            }
        }
    }

    /** 고른 것 중 완성된 작업의 SRT를 [tree] 폴더에 한꺼번에 저장한다. */
    fun saveSrtSelected(tree: Uri, mode: SubtitleMode) {
        val all = chosen()
        val targets = BatchSelection.exportable(all)
        clearSelection()
        viewModelScope.launch {
            val exporter = SrtExporter(app)
            val rule = app.settings.settings.first().fileNames
            val failed = mutableListOf<String>()
            for (j in targets) {
                try {
                    exporter.writeInto(tree, SrtFileName.of(j.displayName, mode, rule), app.store.segments(j.id), mode)
                    app.outputs.srtSaved(j.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed += j.displayName
                }
            }
            val saved = targets.size - failed.size
            val skipped = BatchSelection.skippedNote(all.size, targets.size, "완성되지 않은")
            message.value = when {
                targets.isEmpty() -> "저장할 자막이 없어요. 자막이 완성된 작업만 저장할 수 있어요."
                failed.isEmpty() -> "SRT 파일 ${saved}개를 저장했어요.$skipped"
                else -> "SRT 파일 ${saved}개를 저장하고 ${failed.size}개는 저장하지 못했어요: ${failed.joinToString(", ")}$skipped"
            }
        }
    }

    /** 고른 것 중 완성된 작업의 자막 입힌 동영상을 백그라운드 대기열에 맡긴다. */
    fun burnInSelected(mode: SubtitleMode) {
        val all = chosen()
        val targets = BatchSelection.exportable(all)
        clearSelection()
        viewModelScope.launch {
            targets.forEach { app.burnIns.add(it.id, mode) }
            if (targets.isNotEmpty()) BurnInScheduler.kick(app)
            message.value = if (targets.isEmpty()) {
                "만들 수 있는 동영상이 없어요. 자막이 완성된 작업만 만들 수 있어요."
            } else {
                "자막 입힌 동영상 ${targets.size}개를 맡겼어요. 하나씩 차례로 만들고, 다 되면 알림으로 알려 드려요." +
                    BatchSelection.skippedNote(all.size, targets.size, "완성되지 않은")
            }
        }
    }

    fun deleteSelected() {
        val targets = chosen()
        clearSelection()
        removeFromList(targets.map { it.id })
    }

    /** 작업을 지운다. 처리 중이면 대기열 처리기가 알아서 멈추고, 맡겨 둔 자막 입힌 동영상도 뺀다. */
    private suspend fun remove(job: Job) {
        JobScheduler.cancelLegacy(app, job.id)
        app.burnIns.remove(job.id)
        app.store.delete(job.id)
        AndroidPipelineEnv.deleteJobFiles(app, job.id)
        app.thumbnails.forget(job.id)
        app.outputs.forget(job.id)
        withContext(Dispatchers.IO) { app.sync.delete(job.id) }
    }

    companion object {
        const val UNDO_WINDOW_MS = 6_000L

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
