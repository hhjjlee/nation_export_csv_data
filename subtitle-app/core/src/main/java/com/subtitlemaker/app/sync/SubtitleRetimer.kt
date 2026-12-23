package com.subtitlemaker.app.sync

import com.subtitlemaker.app.data.JobStore
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SegmentEdits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 한 줄을 재생 위치에 맞출 때 함께 옮길 범위. */
enum class AnchorScope { FROM_HERE, EVERYTHING, ONLY_THIS }

/**
 * 한 작업의 자막을 고친다. 시간을 바꾸는 편집(전체 이동·한 줄 기준 맞추기·자동 맞추기)은 처음 할 때 바꾸기 전의 시간을
 * 남겨 두어, 나중에 몇 번을 더 고쳤든 [undo] 한 번으로 그때로 돌아갈 수 있다. 편집은 한 번에 하나씩만 한다.
 */
class SubtitleRetimer(private val store: JobStore, private val files: SyncFiles, val jobId: Long) {
    private val lock = Mutex()

    fun canUndo(): Boolean = files.hasBackup(jobId)

    /** 시간과 상관없는 편집(글 고치기 등). */
    suspend fun edit(f: (List<Segment>) -> List<Segment>) = lock.withLock {
        store.replaceSegments(jobId, f(store.segments(jobId)))
    }

    suspend fun shiftAll(deltaMs: Long): Boolean = retime { SegmentEdits.shiftAll(it, deltaMs) }

    /** [index] 줄이 [positionMs]에 시작하도록 옮긴다. 함께 옮길 줄은 [scope]로 고른다. */
    suspend fun anchor(index: Int, positionMs: Long, scope: AnchorScope): Boolean = retime { before ->
        val line = before.firstOrNull { it.index == index } ?: return@retime before
        when (scope) {
            AnchorScope.FROM_HERE -> SegmentEdits.shiftFrom(before, index, positionMs - line.startMs)
            AnchorScope.EVERYTHING -> SegmentEdits.shiftAll(before, positionMs - line.startMs)
            AnchorScope.ONLY_THIS -> SegmentEdits.moveTo(before, index, positionMs)
        }
    }

    /** 자막 시간을 [speech](영상의 말소리)에 맞춘다. */
    suspend fun align(speech: SpeechActivity): SyncResult {
        var result: SyncResult? = null
        retime { before -> withContext(Dispatchers.Default) { SubtitleSync.align(before, speech) }.also { result = it }.segments }
        return checkNotNull(result)
    }

    /** 줄을 지운다. 남은 줄의 번호가 다시 매겨지므로, 남겨 둔 시간도 같은 번호를 따라가게 한다. */
    suspend fun delete(index: Int) = lock.withLock {
        val before = store.segments(jobId)
        store.replaceSegments(jobId, SegmentEdits.delete(before, index))
        files.backup(jobId)?.let { files.saveBackup(jobId, SyncBackup.afterDelete(it, before, index)) }
    }

    /** 시간을 처음 바꾸기 전으로 되돌린다(글은 그대로). 되돌릴 게 없으면 false. */
    suspend fun undo(): Boolean = lock.withLock {
        val backup = files.backup(jobId) ?: return@withLock false
        store.replaceSegments(jobId, SyncBackup.restore(store.segments(jobId), backup))
        files.deleteBackup(jobId)
        true
    }

    /** 이 작업의 싱크 자료를 모두 지운다(자막을 처음부터 다시 만들 때). */
    suspend fun forget() = lock.withLock { files.delete(jobId) }

    private suspend fun retime(f: suspend (List<Segment>) -> List<Segment>): Boolean = lock.withLock {
        val before = store.segments(jobId)
        val after = f(before)
        if (after == before) return@withLock false
        if (!files.hasBackup(jobId)) files.saveBackup(jobId, SyncBackup.of(before))
        store.replaceSegments(jobId, after)
        true
    }
}
