package com.subtitlemaker.app.ui.cut

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.subtitlemaker.app.App
import com.subtitlemaker.app.capture.FrameReader
import com.subtitlemaker.app.cut.CutClip
import com.subtitlemaker.app.cut.CutJob
import com.subtitlemaker.app.cut.CutLook
import com.subtitlemaker.app.cut.CutProject
import com.subtitlemaker.app.cut.CutSave
import com.subtitlemaker.app.cut.CutScheduler
import com.subtitlemaker.app.cut.CutSort
import com.subtitlemaker.app.cut.CutSorter
import com.subtitlemaker.app.cut.CutSource
import com.subtitlemaker.app.cut.CutSubtitle
import com.subtitlemaker.app.cut.CutSubtitles
import com.subtitlemaker.app.cut.CutTimeline
import com.subtitlemaker.app.cut.SourceInfo
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.model.displayText
import com.subtitlemaker.app.share.JobStarter
import com.subtitlemaker.app.ui.messageKo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 동영상 편집기(컷편집·나누기·순서 바꾸기·이어붙이기). 바꿀 때마다 저절로 저장해서([CutProjectStore]) 나중에 이어서 고칠 수 있다.
 * [projectId]가 null이면 새 편집(처음 동영상을 넣을 때 저장을 시작한다).
 */
class CutEditorViewModel(private val app: App, projectId: Long?) : ViewModel() {
    val sources = MutableStateFlow<List<CutSource>>(emptyList())
    val clips = MutableStateFlow<List<CutClip>>(emptyList())

    /** 자막(원본 동영상 시각). 화면에는 [CutSubtitles.placed]로 결과 위에 놓아 보여 준다. */
    val subtitles = MutableStateFlow<List<CutSubtitle>>(emptyList())

    /** 자동 자막을 만드는 중인 받아쓰기 작업: 동영상 번호 → 작업 번호. */
    val subtitleJobs = MutableStateFlow<Map<Int, Long>>(emptyMap())

    /** 화질 손보기(밝기·대비·채도·선명도·키우기). 결과 전체에 적용한다. */
    val look = MutableStateFlow(CutLook())

    /** 자동 자막 진행 글("자막 만드는 중 · 동영상 2개 · 받아쓰기 40%"). 없으면 null. */
    val subtitleStatus = MutableStateFlow<String?>(null)

    /** 지울 구간의 시작·끝으로 표시한 시각(결과 동영상 위). */
    val markStart = MutableStateFlow<Long?>(null)
    val markEnd = MutableStateFlow<Long?>(null)

    val loading = MutableStateFlow(false)
    val canUndo = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    /** 되돌리기: 조각과 자막을 함께 기억한다. */
    private data class Snap(val clips: List<CutClip>, val subs: List<CutSubtitle>)
    private val history = ArrayDeque<Snap>()
    private val thumbs = LruCache<String, Bitmap>(60)

    private var id: Long? = projectId
    val title = MutableStateFlow("동영상 편집")

    /** 불러온 편집에서 보던 위치. 화면이 처음 한 번 그 자리로 간다. */
    val startPositionMs = MutableStateFlow<Long?>(null)

    /** 불러왔는데 지금은 읽을 수 없는 동영상(지웠거나 옮김) 이름. */
    val missing = MutableStateFlow<List<String>>(emptyList())

    @Volatile private var lastPositionMs = 0L
    private var saveJob: kotlinx.coroutines.Job? = null
    private var watchJob: kotlinx.coroutines.Job? = null

    init {
        if (projectId != null) {
            viewModelScope.launch {
                loading.value = true
                val p = withContext(Dispatchers.IO) { app.cutProjects.load(projectId) }
                if (p == null) {
                    id = null
                    message.value = "저장한 편집을 찾지 못했어요. 새로 시작해요."
                } else {
                    title.value = p.title
                    sources.value = p.sources
                    clips.value = p.clips
                    markStart.value = p.markStartMs
                    markEnd.value = p.markEndMs
                    subtitles.value = p.subtitles
                    subtitleJobs.value = p.subtitleJobs
                    look.value = p.look.clamped()
                    if (p.subtitleJobs.isNotEmpty()) watchSubtitleJobs()
                    lastPositionMs = p.positionMs
                    startPositionMs.value = p.positionMs
                    missing.value = withContext(Dispatchers.IO) {
                        p.clips.map { it.source }.distinct().mapNotNull { i -> p.sources.getOrNull(i) }
                            .filter { s -> FrameReader.open(app, Uri.parse(s.uri))?.use { true } != true }
                            .map { it.name }
                    }
                }
                loading.value = false
            }
        }
    }

    /** 고른 동영상들을 뒤에 붙인다(고른 순서대로). 읽을 수 없는 것은 건너뛰고 알려 준다. */
    fun add(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            loading.value = true
            val added = mutableListOf<CutSource>()
            val failedUris = mutableListOf<Uri>()
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    try {
                        app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: SecurityException) {
                        // 오래 쓰는 권한을 못 받아도 이 화면에 있는 동안은 읽을 수 있다.
                    }
                    val reader = FrameReader.open(app, uri)
                    val source = reader?.use { r -> CutSource(uri.toString(), nameOf(uri), r.durationMs, r.width, r.height) }
                        ?.let { SourceInfo.fill(app, it) }
                    if (source == null || source.durationMs <= 0) failedUris += uri else added += source
                }
            }
            loading.value = false
            if (added.isNotEmpty()) {
                change {
                    var list = it
                    val start = sources.value.size
                    sources.value = sources.value + added
                    added.forEachIndexed { i, s -> list = CutTimeline.append(list, start + i, s.durationMs) }
                    list
                }
            }
            if (failedUris.isNotEmpty()) {
                // WMV 등 편집기가 못 여는 형식: 앱 안 FFmpeg로 MP4를 만들어 갤러리에 둔다(그 MP4를 다시 넣으면 편집할 수 있다).
                app.converts.enqueueAll(failedUris.map { u ->
                    com.subtitlemaker.app.convert.ConvertTask(
                        com.subtitlemaker.app.convert.ConvertQueue.newId(), com.subtitlemaker.app.convert.ConvertKind.VIDEO, u.toString(),
                        com.subtitlemaker.app.convert.ConvertQueue.displayName(app, u), container = com.subtitlemaker.app.convert.VideoContainer.MP4,
                    )
                })
                message.value = "동영상 ${failedUris.size}개는 편집기에서 바로 열 수 없는 형식이라 MP4로 바꾸고 있어요(🧰 도구에서 진행 확인). " +
                    "다 되면 갤러리 Movies/SubtitleApp의 MP4를 넣어 주세요."
            }
        }
    }

    fun split(atMs: Long) {
        val before = clips.value
        change { CutTimeline.split(it, atMs) }
        if (clips.value == before) message.value = "조각 끝에 너무 가까워 나눌 수 없어요. 조금 옮긴 뒤 다시 눌러 주세요."
    }

    fun markStartAt(ms: Long) {
        markStart.value = ms
        saveSoon()
    }

    fun markEndAt(ms: Long) {
        markEnd.value = ms
        saveSoon()
    }

    fun clearMarks() {
        markStart.value = null
        markEnd.value = null
        saveSoon()
    }

    /** 화면이 보던 위치를 알려 준다(다음에 열 때 그 자리로). */
    fun rememberPosition(ms: Long) {
        lastPositionMs = ms
    }

    /** 화면을 나갈 때: 보던 위치까지 바로 저장한다(작은 파일이라 바로 쓴다: 목록 화면이 곧바로 새 내용을 읽도록). */
    fun saveNow() {
        saveJob?.cancel()
        val p = snapshot() ?: return
        try {
            app.cutProjects.save(p)
        } catch (_: java.io.IOException) {
            // 나가는 중이라 알릴 곳이 없다. 400ms 전의 자동 저장본이 남아 있다.
        }
    }

    /** 표시한 구간을 지운다. */
    fun deleteMarked() {
        val a = markStart.value ?: return
        val b = markEnd.value ?: return
        val before = clips.value
        change { CutTimeline.removeRange(it, a, b) }
        if (clips.value == before) message.value = "지울 구간이 너무 짧아요(0.1초 이상)." else clearMarks()
    }

    fun remove(index: Int) = change { CutTimeline.remove(it, index) }

    fun move(index: Int, by: Int) = change { CutTimeline.move(it, index, index + by) }

    fun undo() {
        val last = history.removeLastOrNull() ?: return
        clips.value = last.clips
        subtitles.value = last.subs
        canUndo.value = history.isNotEmpty()
        saveSoon()
    }

    /**
     * 조각을 [by] 기준으로 늘어놓는다(되돌리기 가능). 같은 동영상의 조각끼리는 시간 순서 그대로 붙어 있다.
     * 날짜·크기를 아직 모르는 동영상(1.0.24 이전에 넣은 것)은 먼저 읽는다.
     */
    fun sort(by: CutSort, descending: Boolean) {
        viewModelScope.launch {
            if (by == CutSort.NAME || by == CutSort.LENGTH || by == CutSort.PICKED) {
                applySort(by, descending)
                return@launch
            }
            val need = clips.value.map { it.source }.distinct().filter { i -> sources.value.getOrNull(i)?.let { !SourceInfo.known(it) } == true }
            if (need.isNotEmpty()) {
                loading.value = true
                val filled = withContext(Dispatchers.IO) { sources.value.mapIndexed { i, s -> if (i in need) SourceInfo.fill(app, s) else s } }
                sources.value = filled
                loading.value = false
            }
            val used = clips.value.map { it.source }.distinct().mapNotNull { sources.value.getOrNull(it) }
            val unknown = used.count { s ->
                when (by) {
                    CutSort.TAKEN -> s.takenAt <= 0 && s.modifiedAt <= 0
                    CutSort.MODIFIED -> s.modifiedAt <= 0
                    else -> s.sizeBytes <= 0
                }
            }
            applySort(by, descending)
            if (unknown > 0) message.value = "동영상 ${unknown}개는 ${by.label}를 알 수 없어 ${if (descending) "맨 뒤" else "맨 앞"}에 두었어요."
            else if (by == CutSort.TAKEN && used.any { it.takenAt <= 0 }) message.value = "찍은 날짜가 없는 동영상은 수정한 날짜로 정렬했어요."
        }
    }

    private fun applySort(by: CutSort, descending: Boolean) {
        val before = clips.value
        change { CutSorter.sort(it, sources.value, by, descending) }
        if (clips.value == before) message.value = "이미 그 순서예요."
    }

    fun reverseOrder() = change { CutSorter.reverse(it) }

    // ---------- 자막 ----------

    /** 결과 위 [startMs]~[endMs]에 자막 한 줄을 넣는다. 그 시작이 든 조각 안으로 자른다. */
    fun addSubtitle(startMs: Long, endMs: Long, text: String): Boolean {
        val sub = CutSubtitles.toSource(clips.value, startMs, endMs, text.trim()) ?: run {
            message.value = "자막이 너무 짧아요(0.2초 이상, 조각 끝에 너무 붙지 않게)."
            return false
        }
        if (sub.text.isEmpty()) return false
        changeSubs { it + sub }
        return true
    }

    /** [old] 줄을 결과 위 [startMs]~[endMs], [text]로 바꾼다. 글을 비우면 지운다. */
    fun updateSubtitle(old: CutSubtitle, startMs: Long, endMs: Long, text: String): Boolean {
        if (text.isBlank()) {
            removeSubtitle(old)
            return true
        }
        val sub = CutSubtitles.toSource(clips.value, startMs, endMs, text.trim()) ?: run {
            message.value = "자막이 너무 짧아요(0.2초 이상, 조각 끝에 너무 붙지 않게)."
            return false
        }
        changeSubs { list -> list.map { if (it == old) sub else it } }
        return true
    }

    fun removeSubtitle(old: CutSubtitle) = changeSubs { list -> list.filterNot { it == old } }

    /** 자막을 모두 지운다(되돌리기 가능). */
    fun clearSubtitles() = changeSubs { emptyList() }

    /**
     * 쓰는 동영상마다 자동으로 자막을 만든다(받아쓰기·번역은 설정대로, 첫 화면의 작업 목록에도 보인다).
     * 같은 동영상으로 이미 다 만든 작업이 있으면 그 자막을 바로 가져온다.
     */
    fun autoSubtitles() {
        viewModelScope.launch {
            val used = clips.value.map { it.source }.distinct().filter { it !in subtitleJobs.value }
            if (used.isEmpty()) {
                message.value = if (subtitleJobs.value.isNotEmpty()) "이미 자막을 만드는 중이에요." else "조각이 없어요."
                return@launch
            }
            val jobs = app.store.observeAll().first()
            val start = mutableListOf<Int>()
            var imported = 0
            for (i in used) {
                val src = sources.value.getOrNull(i) ?: continue
                val done = jobs.filter { it.sourceUri == src.uri && it.stage == Stage.DONE }.maxByOrNull { it.createdAt }
                if (done != null && importJob(i, done.id)) imported++ else start += i
            }
            if (start.isNotEmpty()) {
                val ids = JobStarter.startAll(app, start.map { i -> Uri.parse(sources.value[i].uri) to sources.value[i].name })
                subtitleJobs.value = subtitleJobs.value + start.zip(ids)
                saveSoon()
                watchSubtitleJobs()
            }
            message.value = when {
                start.isEmpty() -> "이미 만들어 둔 자막을 가져왔어요(동영상 ${imported}개)."
                imported > 0 -> "동영상 ${imported}개는 만들어 둔 자막을 가져왔고, ${start.size}개는 지금 만들어요."
                else -> "자막을 만들기 시작했어요(동영상 ${start.size}개). 화면을 나가도 계속하고, 다시 열면 이어서 가져와요."
            }
        }
    }

    /** 만드는 중인 자막을 그만 기다린다(작업은 첫 화면 목록에 남는다). */
    fun stopWaitingSubtitles() {
        watchJob?.cancel()
        subtitleJobs.value = emptyMap()
        subtitleStatus.value = null
        saveSoon()
    }

    private fun watchSubtitleJobs() {
        if (watchJob?.isActive == true) return
        watchJob = viewModelScope.launch {
            app.store.observeAll().collect { all ->
                val waiting = subtitleJobs.value
                if (waiting.isEmpty()) {
                    subtitleStatus.value = null
                    watchJob?.cancel()
                    return@collect
                }
                val byId = all.associateBy { it.id }
                val running = mutableListOf<Job>()
                for ((source, jobId) in waiting) {
                    val job = byId[jobId]
                    when (job?.stage) {
                        Stage.DONE -> {
                            subtitleJobs.value = subtitleJobs.value - source
                            if (importJob(source, jobId)) message.value = "${sources.value.getOrNull(source)?.name ?: "동영상"} 자막을 넣었어요."
                        }
                        Stage.FAILED, Stage.CANCELLED, null -> {
                            subtitleJobs.value = subtitleJobs.value - source
                            message.value = "${sources.value.getOrNull(source)?.name ?: "동영상"} 자막을 만들지 못했어요: " +
                                (job?.errorKind?.messageKo() ?: if (job == null) "작업이 지워졌어요." else "멈췄어요.")
                        }
                        else -> running += job
                    }
                }
                subtitleStatus.value = if (running.isEmpty()) null else {
                    val p = running.map { it.progress.coerceIn(0f, 1f) }.average()
                    "자막 만드는 중 · 동영상 ${running.size}개 · ${(p * 100).toInt()}% (${stageText(running.first().stage)})"
                }
                saveSoon()
            }
        }
    }

    private fun stageText(stage: Stage) = when (stage) {
        Stage.QUEUED -> "기다리는 중"
        Stage.COPYING -> "동영상 읽는 중"
        Stage.EXTRACTING -> "소리 꺼내는 중"
        Stage.TRANSCRIBING -> "받아쓰는 중"
        Stage.TRANSLATING -> "번역하는 중"
        else -> ""
    }

    /** 다 만든 작업 [jobId]의 자막을 [source]번 동영상 자막으로 넣는다(그 동영상의 예전 자막은 바뀐다). */
    private suspend fun importJob(source: Int, jobId: Long): Boolean {
        val segments = withContext(Dispatchers.IO) { app.store.segments(jobId) }
        if (segments.isEmpty()) return false
        val mode = app.settings.settings.first().defaultMode
        changeSubs { CutSubtitles.replaceSource(it, source, segments) { s -> s.displayText(mode) } }
        return true
    }

    /** SRT·자막 입히기용: 결과 동영상 위의 자막. */
    fun setLook(value: CutLook) {
        val v = value.clamped()
        if (v == look.value) return
        look.value = v
        saveSoon()
    }

    fun timelineSegments() = CutSubtitles.segments(clips.value, subtitles.value)

    /** 맡긴다. 만드는 일은 백그라운드에서(알림으로 진행·결과). */
    fun save(mode: CutSave, burnSubtitles: Boolean, customName: String? = null) {
        val list = clips.value
        if (list.isEmpty()) return
        val first = sources.value.getOrNull(list.first().source) ?: return
        val subs = if (burnSubtitles) subtitles.value else emptyList()
        CutScheduler.enqueue(app, CutJob(sources.value, list, mode, first.name, subs, customName = customName?.trim()?.takeIf { it.isNotEmpty() }, look = look.value))
        message.value = if (mode == CutSave.JOIN) "만들기 시작했어요. 다 되면 알림으로 알려 드려요(화면을 나가도 계속)."
        else "조각 ${list.size}개를 따로 만들기 시작했어요. 다 되면 알림으로 알려 드려요."
    }

    /** 조각 처음 장면(작게). */
    suspend fun thumbnail(clip: CutClip): Bitmap? {
        val source = sources.value.getOrNull(clip.source) ?: return null
        val key = "${source.uri}@${clip.startMs}"
        thumbs.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            FrameReader.open(app, Uri.parse(source.uri))?.use { it.scaled(clip.startMs, 160, 90) }
        }?.also { thumbs.put(key, it) }
    }

    private fun change(f: (List<CutClip>) -> List<CutClip>) {
        val before = clips.value
        val after = f(before)
        if (after == before) return
        remember()
        clips.value = after
        canUndo.value = true
        saveSoon()
    }

    private fun changeSubs(f: (List<CutSubtitle>) -> List<CutSubtitle>) {
        val before = subtitles.value
        val after = f(before)
        if (after == before) return
        remember()
        subtitles.value = after
        canUndo.value = true
        saveSoon()
    }

    private fun remember() {
        history.addLast(Snap(clips.value, subtitles.value))
        while (history.size > 50) history.removeFirst()
    }

    /** 지금 편집을 저장할 모양. 아직 아무것도 넣지 않았으면 null. */
    private fun snapshot(): CutProject? {
        if (sources.value.isEmpty()) return null
        val pid = id ?: System.currentTimeMillis().also { id = it }
        if (title.value == "동영상 편집") title.value = CutProject.titleFrom(sources.value)
        return CutProject(
            id = pid,
            title = title.value,
            sources = sources.value,
            clips = clips.value,
            positionMs = lastPositionMs,
            markStartMs = markStart.value,
            markEndMs = markEnd.value,
            subtitles = subtitles.value,
            subtitleJobs = subtitleJobs.value,
            look = look.value,
            updatedAt = System.currentTimeMillis(),
        )
    }

    /** 잇달아 바꿀 때 한 번만 쓰도록 잠깐 기다렸다가 저장한다. */
    private fun saveSoon() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            kotlinx.coroutines.delay(400)
            val p = snapshot() ?: return@launch
            try {
                withContext(Dispatchers.IO) { app.cutProjects.save(p) }
            } catch (e: java.io.IOException) {
                message.value = "편집 내용을 저장하지 못했어요: ${e.message}"
            }
        }
    }

    private fun nameOf(uri: Uri): String = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "동영상.mp4"
}
