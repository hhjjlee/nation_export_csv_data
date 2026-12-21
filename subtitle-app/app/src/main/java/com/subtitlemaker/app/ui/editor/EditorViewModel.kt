package com.subtitlemaker.app.ui.editor

import com.subtitlemaker.app.convert.ConvertKind
import com.subtitlemaker.app.convert.ConvertQueue
import com.subtitlemaker.app.convert.ConvertTask
import com.subtitlemaker.app.convert.PlayableCopies
import com.subtitlemaker.app.usage.Money
import com.subtitlemaker.app.usage.UsageReport
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.subtitlemaker.app.App
import com.subtitlemaker.app.audio.AudioExtractor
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
import com.subtitlemaker.app.export.JobSource
import com.subtitlemaker.app.export.SrtExporter
import com.subtitlemaker.app.export.source
import com.subtitlemaker.app.edit.VideoEdit
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SegmentEdits
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.TokenUsage
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.sync.AnchorScope
import com.subtitlemaker.app.sync.SpeechActivity
import com.subtitlemaker.app.sync.SpeechEnvelope
import com.subtitlemaker.app.sync.SubtitleRetimer
import com.subtitlemaker.app.sync.SyncText
import com.subtitlemaker.app.translate.Pricing
import com.subtitlemaker.app.translate.TranslatorId
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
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

/** 자동 싱크 맞추기가 지금 하는 일. [fraction]이 null이면 얼마나 남았는지 모르는 단계다. */
data class SyncProgress(val text: String, val fraction: Float?)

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

    private val retimer = SubtitleRetimer(app.store, app.sync, jobId)

    /** 자동 싱크 맞추기 진행 상태. 하고 있지 않으면 null. */
    val syncProgress = MutableStateFlow<SyncProgress?>(null)

    /** 싱크를 맞추기 전 시간으로 되돌릴 수 있는지. */
    val canUndoSync = MutableStateFlow(false)
    private var syncJob: kotlinx.coroutines.Job? = null

    init {
        // 다 만들었거나 실패했을 때, 이 화면이 열려 있으면 바로 알려 준다(닫혀 있으면 알림으로 알린다).
        viewModelScope.launch {
            app.burnIns.events.filter { it.jobId == jobId }.collect { message.value = it.message }
        }
        refreshUndo()
        viewModelScope.launch {
            val j = job.filterNotNull().first()
            val needs = withContext(Dispatchers.IO) { PlayableCopies.existing(jobId) != null || PlayableCopies.needsConversion(j) }
            needsPlayable.value = needs
            // 이 기능 전에 끝난 작업도 열면 재생용 MP4를 만든다.
            if (needs && PlayableCopies.existing(jobId) == null && !app.converts.playablePending(jobId)) makePlayable()
        }
        viewModelScope.launch {
            app.converts.events.filter { "재생용" in it }.collect { message.value = it }
        }
    }

    /**
     * 볼 동영상: 앱 안 사본 → 원본. 원본을 지웠고 사본도 없으면 자막 입힌 영상으로 본다
     * (그때는 자막이 이미 그려져 있어 캡처·GIF·편집에 자막을 또 넣지 않는다).
     */
    fun source(j: Job): JobSource = j.source(app.outputs.all.value[j.id])

    /** 장면 캡처와 GIF 만들기. 화면을 닫으면 하던 GIF 만들기는 멈춘다. */
    val tools = EditorTools(app, viewModelScope, { segments.value }) { message.value = it }

    val deleteFlow = com.subtitlemaker.app.ui.OriginalDeleteFlow(app, viewModelScope) { message.value = it }

    fun deleteOriginal() = deleteFlow.start(listOf(jobId))

    /** 이 작업에 든 API 금액(앱이 직접 센 사용량 × 가격표, 추정). 기록이 없으면(예전 작업) 번역 토큰 수만. */
    val costText: StateFlow<String> = combine(job, app.usage.records, app.usage.config) { j, records, config ->
        val mine = records.filter { it.jobId == jobId }
        if (mine.isEmpty()) {
            if (j == null || j.inputTokens + j.outputTokens == 0L) "API 금액: 기록 없음 (폰 안 받아쓰기이거나 예전 작업)"
            else "번역 토큰 입력 ${Money.tokens(j.inputTokens)} · 출력 ${Money.tokens(j.outputTokens)}"
        } else {
            val usd = UsageReport.jobUsd(records, jobId, config.prices)
            "이 작업 API 금액 ≈ ${config.money(usd)} · 요청 ${mine.size}번 · 토큰 ${Money.tokens(mine.sumOf { it.input + it.output })}"
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, "")

    /** WMV 등 앱 안에서 바로 못 보는 형식인지(파일을 한 번 살핀다). */
    private val needsPlayable = MutableStateFlow(false)

    /** 재생용 MP4 상태: null이면 바꿀 필요 없음. */
    val playable: StateFlow<PlayableState?> = combine(needsPlayable, app.converts.tasks, app.converts.progress, job) { needs, tasks, progress, _ ->
        if (!needs) return@combine null
        val ready = PlayableCopies.existing(jobId) != null
        val task = tasks.firstOrNull { it.kind == ConvertKind.PLAYABLE && it.jobId == jobId }
        PlayableState(ready, task != null, progress?.takeIf { task != null && it.first == task.id }?.second)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun makePlayable() {
        val j = job.value ?: return
        app.converts.enqueue(ConvertTask(ConvertQueue.newId(), ConvertKind.PLAYABLE, j.sourceUri, j.displayName, jobId = j.id))
    }

    private fun refreshUndo() {
        canUndoSync.value = retimer.canUndo()
    }

    /** 자막을 고친다. [done]은 고친 뒤 보여 줄 말(바뀐 게 있었는지를 받는다). */
    private fun change(done: (Boolean) -> String? = { null }, block: suspend () -> Boolean) {
        viewModelScope.launch {
            try {
                val changed = withContext(Dispatchers.IO) { block() }
                done(changed)?.let { message.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = "자막을 고치지 못했어요: ${e.message}"
            }
            refreshUndo()
        }
    }

    fun shift(deltaMs: Long) = change { retimer.shiftAll(deltaMs) }

    /** 설정의 찾아 바꾸기 규칙을 이 자막에 적용한다. */
    fun applyReplaceRules() {
        val rules = settings.value.replaceRules
        if (com.subtitlemaker.app.rules.RuleLines.parse(rules, allowEmptyTarget = true).isEmpty()) {
            message.value = "찾아 바꾸기 규칙이 없어요. 설정 → 규칙에서 먼저 적어 주세요."
            return
        }
        var count = 0
        change(done = { if (count > 0) "찾아 바꾸기 규칙으로 ${count}줄을 고쳤어요." else "규칙에 맞는 말이 없어 고친 줄이 없어요." }) {
            retimer.edit { list -> com.subtitlemaker.app.rules.ReplaceRules.apply(list, rules).also { count = it.changedLines }.segments }
            count > 0
        }
    }

    fun update(index: Int, startMs: Long, endMs: Long, source: String, korean: String?) = change {
        retimer.edit { SegmentEdits.update(it, index, startMs, endMs, source, korean) }
        true
    }

    fun delete(index: Int) = change {
        retimer.delete(index)
        true
    }

    /** [index] 줄이 [positionMs](지금 재생 위치)에 뜨도록 옮긴다. */
    fun anchor(index: Int, positionMs: Long, scope: AnchorScope) = change(
        done = { moved -> if (moved) "재생 위치에 맞췄어요. 마음에 안 들면 ‘되돌리기’를 누르세요." else "이미 그 위치에 있어요." },
    ) { retimer.anchor(index, positionMs, scope) }

    fun undoSync() = change(done = { undone -> if (undone) "싱크를 맞추기 전 시간으로 되돌렸어요." else null }) { retimer.undo() }

    /**
     * 영상의 말소리가 시작하는 곳을 찾아 자막 시간을 맞춘다. API를 쓰지 않고 폰 안에서만 한다.
     * 화면을 벗어나면 멈춘다(그때까지 자막은 바뀌지 않는다).
     */
    fun autoSync() {
        if (syncJob?.isActive == true) return
        syncJob = viewModelScope.launch {
            syncProgress.value = SyncProgress("말소리를 찾는 중…", null)
            try {
                val envelope = soundEnvelope()
                val speech = withContext(Dispatchers.Default) { SpeechActivity.detect(envelope) }
                val result = withContext(Dispatchers.IO) { retimer.align(speech) }
                message.value = SyncText.summary(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: FileNotFoundException) {
                message.value = "동영상 사본이 없어 소리를 다시 꺼낼 수 없어요. 대사가 시작될 때 그 줄의 ◎ 단추를 눌러 직접 맞춰 보세요."
            } catch (e: Exception) {
                message.value = "싱크를 자동으로 맞추지 못했어요: ${e.message}"
            } finally {
                syncProgress.value = null
                refreshUndo()
            }
        }
    }

    fun cancelAutoSync() {
        syncJob?.cancel()
    }

    /**
     * 이 영상의 소리 크기 흐름. 자막을 만들 때 남겨 둔 것이 있으면 바로 쓰고, 없으면(이 기능이 생기기 전에 만든 자막)
     * 동영상 사본에서 소리를 다시 꺼내 잰 뒤 남겨 둔다.
     *
     * 소리는 자막 만들기와 다른 임시 파일에 꺼내고 끝나면 지운다: 자막 만들기가 쓰는 소리 파일과 추출 기록은 건드리지 않는다.
     * 한 번에 하나씩만 한다(같은 작업을 두 화면에서 열어도 같은 임시 파일에 함께 쓰지 않게).
     */
    private suspend fun soundEnvelope(): SpeechEnvelope = extracting.withLock {
        withContext(Dispatchers.IO) { app.sync.envelope(jobId) }?.let { return@withLock it }
        val video = app.store.get(jobId)?.videoPath?.let(::File)?.takeIf { it.isFile }
            ?: throw FileNotFoundException("동영상 사본이 없어요.")
        val scratch = File(app.cacheDir, "sync-$jobId.pcm")
        try {
            // 앱이 꺼지는 바람에 남은 조각이 있으면 지우고 새로 꺼낸다.
            withContext(Dispatchers.IO) { PcmCache.clear(scratch) }
            val pcm = AudioExtractor(app).extract(video, scratch, { p ->
                syncProgress.value = SyncProgress("동영상에서 소리를 다시 꺼내는 중…", p.coerceIn(0f, 1f) * EXTRACT_SHARE)
            })
            val envelope = withContext(Dispatchers.Default) {
                SpeechEnvelope.of(pcm) { p ->
                    ensureActive()
                    syncProgress.value = SyncProgress("말소리를 찾는 중…", EXTRACT_SHARE + p * (1 - EXTRACT_SHARE))
                }
            }
            withContext(Dispatchers.IO) { app.sync.saveEnvelope(jobId, envelope) }
            envelope
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { PcmCache.clear(scratch) }
        }
    }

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

    /** 이 동영상으로 이미 맡긴 것이 있을 때 알릴 말. */
    private fun alreadyQueued(): String =
        if (app.burnIns.requests.value.firstOrNull { it.jobId == jobId }?.edit != null) "편집한 동영상을 만들고 있어요. 끝난 뒤에 다시 해 주세요."
        else "자막 입힌 동영상을 만들고 있어요. 끝난 뒤에 다시 해 주세요."

    /** 자막 입힌 동영상 만들기를 백그라운드 대기열에 맡긴다. 화면을 나가거나 앱을 닫아도 계속 만든다. */
    fun burnIn(mode: SubtitleMode) {
        viewModelScope.launch {
            if (!app.burnIns.add(jobId, mode)) {
                message.value = alreadyQueued()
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

    /**
     * [edit]대로 편집한 새 동영상 만들기를 백그라운드 대기열에 맡긴다(원본은 그대로). 자막 입힌 동영상과 같은 대기열에서 차례로 만든다.
     * [rememberSubtitles]: 자막 넣기를 고를 수 있었다(다음 캡처·GIF·편집의 기본값으로 남긴다).
     */
    fun makeEdit(edit: VideoEdit, mode: SubtitleMode, rememberSubtitles: Boolean) {
        viewModelScope.launch {
            if (rememberSubtitles) app.settings.update { it.copy(toolSubtitles = edit.subtitles) }
            if (!app.burnIns.add(jobId, mode, edit)) {
                message.value = alreadyQueued()
                return@launch
            }
            BurnInScheduler.kick(app)
            val ahead = app.burnIns.ahead(jobId) ?: 0
            message.value = if (ahead > 0) {
                "편집한 동영상 만들기를 맡겼어요. 앞의 ${ahead}개를 만든 뒤 시작해요. 앱을 나가도 계속 만들어요."
            } else {
                "편집한 동영상을 만들기 시작했어요. 다른 화면으로 가거나 앱을 나가도 계속 만들어요."
            }
        }
    }

    /** 자막을 처음부터 다시 만든다: 소리 추출부터 다시 하고 지금 자막은 지운다. 화면은 진행 화면으로 바뀐다. */
    fun restart() {
        viewModelScope.launch {
            // 자동 싱크 맞추기를 하던 중이면 다 멈춘 뒤에 시작한다: 뒤늦게 끝나면서 지워진 예전 자막의 시간을 다시 써 넣으면 안 된다.
            syncJob?.cancelAndJoin()
            JobScheduler.cancelLegacy(app, jobId)
            // 이 작업으로 맡겨 둔 자막 입힌 동영상은 지워질 자막으로 만들게 되므로 뺀다.
            app.burnIns.remove(jobId)
            // 예전 자막으로 저장한 파일 기록은 새 자막과 맞지 않는다.
            app.outputs.forget(jobId)
            withContext(Dispatchers.IO) {
                PcmCache.clear(AndroidPipelineEnv.pcmFile(app, jobId))
                AudioReports.delete(app, jobId)
                // 예전 자막의 "맞추기 전 시간"도 새 자막과 맞지 않는다.
                retimer.forget()
            }
            refreshUndo()
            JobRestart.restart(app.store, jobId)
            JobScheduler.kick(app)
        }
    }

    fun cancelBurnIn() {
        viewModelScope.launch { app.burnIns.remove(jobId) }
    }

    private companion object {
        /** 소리를 다시 꺼내야 할 때, 진행 막대에서 꺼내기가 차지하는 몫(나머지는 말소리 찾기). */
        const val EXTRACT_SHARE = 0.9f

        /** 소리 다시 꺼내기는 앱 전체에서 한 번에 하나만(같은 작업의 편집기가 둘 열려 있어도 겹치지 않게). */
        val extracting = Mutex()
    }
}

/** [ready]: 다 만들었음, [queued]: 대기열에 있음, [progress]: 만드는 중이면 진행(0~1). */
data class PlayableState(val ready: Boolean, val queued: Boolean, val progress: Float?)
