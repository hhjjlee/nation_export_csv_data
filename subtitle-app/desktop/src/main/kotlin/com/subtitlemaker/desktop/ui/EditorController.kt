package com.subtitlemaker.desktop.ui

import com.subtitlemaker.app.data.JobStore
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SegmentEdits
import com.subtitlemaker.app.sync.AnchorScope
import com.subtitlemaker.app.sync.SpeechActivity
import com.subtitlemaker.app.sync.SpeechEnvelope
import com.subtitlemaker.app.sync.SubtitleRetimer
import com.subtitlemaker.app.sync.SyncFiles
import com.subtitlemaker.app.sync.SyncText
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 자동 맞추기 진행 상황: 보여 줄 말과 진행률(모르면 null). */
data class SyncStatus(val text: String, val fraction: Float?)

/** 소리 크기의 흐름을 구한다(동영상에서 소리를 다시 꺼내야 하면 진행 상황을 알린다). */
typealias EnvelopeSource = suspend (onProgress: (String, Float?) -> Unit) -> SpeechEnvelope

/**
 * 편집 화면의 동작(휴대폰 편집기와 같은 규칙). 시간을 바꾸는 편집은 처음 할 때의 시간을 남겨 두어 "되돌리기" 한 번으로
 * 돌아갈 수 있다. 결과는 [message]로 알린다.
 */
class EditorController(
    val jobId: Long,
    private val store: JobStore,
    private val syncFiles: SyncFiles,
    private val scope: CoroutineScope,
    private val envelopeSource: EnvelopeSource,
) {
    private val retimer = SubtitleRetimer(store, syncFiles, jobId)
    val segments: Flow<List<Segment>> = store.observeSegments(jobId)
    val message = MutableStateFlow<String?>(null)
    val canUndo = MutableStateFlow(retimer.canUndo())
    val syncProgress = MutableStateFlow<SyncStatus?>(null)
    private var syncJob: Job? = null

    fun clearMessage() {
        message.value = null
    }

    fun shift(deltaMs: Long) = change { retimer.shiftAll(deltaMs) }

    fun updateText(index: Int, source: String, korean: String?) = change {
        retimer.edit { SegmentEdits.update(it, index, source = source, korean = korean) }
        true
    }

    fun updateTimes(index: Int, startMs: Long, endMs: Long) = change {
        retimer.edit { SegmentEdits.update(it, index, startMs = startMs, endMs = endMs) }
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

    fun undo() = change(done = { undone -> if (undone) "싱크를 맞추기 전 시간으로 되돌렸어요." else null }) { retimer.undo() }

    /** 말소리가 시작하는 곳을 찾아 자막 시간을 맞춘다. API를 쓰지 않고 이 PC 안에서만 한다. */
    fun autoSync() {
        if (syncJob?.isActive == true) return
        syncJob = scope.launch {
            syncProgress.value = SyncStatus("말소리를 찾는 중…", null)
            try {
                val envelope = withContext(Dispatchers.IO) { syncFiles.envelope(jobId) }
                    ?: envelopeSource { text, f -> syncProgress.value = SyncStatus(text, f) }
                val speech = withContext(Dispatchers.Default) { SpeechActivity.detect(envelope) }
                val result = withContext(Dispatchers.IO) { retimer.align(speech) }
                message.value = SyncText.summary(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: FileNotFoundException) {
                message.value = "원본 동영상이 없어 소리를 다시 꺼낼 수 없어요. 영상을 틀어 놓고, 대사가 시작될 때 그 줄의 ◎ 단추를 눌러 직접 맞춰 보세요."
            } catch (e: Exception) {
                message.value = "싱크를 자동으로 맞추지 못했어요: ${e.message}"
            } finally {
                syncProgress.value = null
                canUndo.value = retimer.canUndo()
            }
        }
    }

    fun cancelAutoSync() {
        syncJob?.cancel()
    }

    private fun change(done: (Boolean) -> String? = { null }, block: suspend () -> Boolean) {
        scope.launch {
            try {
                val changed = withContext(Dispatchers.IO) { block() }
                done(changed)?.let { message.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = "자막을 고치지 못했어요: ${e.message}"
            }
            canUndo.value = retimer.canUndo()
        }
    }
}
