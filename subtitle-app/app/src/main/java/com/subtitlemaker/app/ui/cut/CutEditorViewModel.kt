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
import com.subtitlemaker.app.cut.CutProject
import com.subtitlemaker.app.cut.CutSave
import com.subtitlemaker.app.cut.CutScheduler
import com.subtitlemaker.app.cut.CutSource
import com.subtitlemaker.app.cut.CutTimeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 동영상 편집기(컷편집·나누기·순서 바꾸기·이어붙이기). 바꿀 때마다 저절로 저장해서([CutProjectStore]) 나중에 이어서 고칠 수 있다.
 * [projectId]가 null이면 새 편집(처음 동영상을 넣을 때 저장을 시작한다).
 */
class CutEditorViewModel(private val app: App, projectId: Long?) : ViewModel() {
    val sources = MutableStateFlow<List<CutSource>>(emptyList())
    val clips = MutableStateFlow<List<CutClip>>(emptyList())

    /** 지울 구간의 시작·끝으로 표시한 시각(결과 동영상 위). */
    val markStart = MutableStateFlow<Long?>(null)
    val markEnd = MutableStateFlow<Long?>(null)

    val loading = MutableStateFlow(false)
    val canUndo = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    private val history = ArrayDeque<List<CutClip>>()
    private val thumbs = LruCache<String, Bitmap>(60)

    private var id: Long? = projectId
    val title = MutableStateFlow("동영상 편집")

    /** 불러온 편집에서 보던 위치. 화면이 처음 한 번 그 자리로 간다. */
    val startPositionMs = MutableStateFlow<Long?>(null)

    /** 불러왔는데 지금은 읽을 수 없는 동영상(지웠거나 옮김) 이름. */
    val missing = MutableStateFlow<List<String>>(emptyList())

    @Volatile private var lastPositionMs = 0L
    private var saveJob: kotlinx.coroutines.Job? = null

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
            var failed = 0
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    try {
                        app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: SecurityException) {
                        // 오래 쓰는 권한을 못 받아도 이 화면에 있는 동안은 읽을 수 있다.
                    }
                    val reader = FrameReader.open(app, uri)
                    val source = reader?.use { r -> CutSource(uri.toString(), nameOf(uri), r.durationMs, r.width, r.height) }
                    if (source == null || source.durationMs <= 0) failed++ else added += source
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
            if (failed > 0) message.value = "동영상 ${failed}개는 이 휴대폰에서 읽을 수 없어 넣지 못했어요."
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
        runCatching { app.cutProjects.save(p) }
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
        clips.value = last
        canUndo.value = history.isNotEmpty()
        saveSoon()
    }

    /** 맡긴다. 만드는 일은 백그라운드에서(알림으로 진행·결과). */
    fun save(mode: CutSave) {
        val list = clips.value
        if (list.isEmpty()) return
        val first = sources.value.getOrNull(list.first().source) ?: return
        CutScheduler.enqueue(app, CutJob(sources.value, list, mode, first.name))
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
        history.addLast(before)
        while (history.size > 50) history.removeFirst()
        clips.value = after
        canUndo.value = true
        saveSoon()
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
