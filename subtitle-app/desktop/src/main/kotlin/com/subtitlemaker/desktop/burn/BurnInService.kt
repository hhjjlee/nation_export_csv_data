package com.subtitlemaker.desktop.burn

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.JobStore
import com.subtitlemaker.app.export.BurnInEvent
import com.subtitlemaker.app.export.BurnInQueue
import com.subtitlemaker.app.export.ExportOutcome
import com.subtitlemaker.app.export.runCancellable
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 자막 입힌 동영상 하나를 만든다(보통 [BurnIn.make]). 진행률은 0~1. 만든 파일을 돌려준다. */
typealias VideoMaker = suspend (job: Job, segments: List<Segment>, mode: SubtitleMode, onProgress: (Float) -> Unit) -> File

/**
 * 자막 입힌 동영상 대기열을 차례로 처리한다(휴대폰 앱과 같은 [BurnInQueue]를 쓴다: 프로그램을 껐다 켜도 이어서 한다).
 * 결과는 [events]로 알리고, 이번 실행에서 만든 파일은 [made]에 남긴다(화면의 "열기" 단추).
 */
class BurnInService(
    val queue: BurnInQueue,
    private val store: JobStore,
    private val scope: CoroutineScope,
    private val maker: VideoMaker,
) {
    private val wakeUp = Channel<Unit>(Channel.CONFLATED)
    private val cancelled = MutableStateFlow<Set<Long>>(emptySet())
    private val _made = MutableStateFlow<Map<Long, File>>(emptyMap())
    val made: StateFlow<Map<Long, File>> = _made
    val events: SharedFlow<BurnInEvent> get() = queue.events
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            while (isActive) {
                val req = queue.peek()
                if (req == null) {
                    wakeUp.receive()
                    continue
                }
                val job = store.get(req.jobId)
                if (job == null) {
                    queue.remove(req.jobId)
                    continue
                }
                cancelled.value = cancelled.value - job.id
                queue.progress.value = job.id to 0f
                val outcome = runCancellable(cancelled = { cancelled.filter { job.id in it }.first() }) {
                    maker(job, store.segments(job.id), req.mode) { p -> queue.progress.value = job.id to p }
                }
                queue.progress.value = null
                when (outcome) {
                    is ExportOutcome.Done -> {
                        _made.value = _made.value + (job.id to outcome.value)
                        queue.events.tryEmit(BurnInEvent(job.id, "자막 입힌 동영상을 만들었어요: ${outcome.value.name}"))
                    }
                    is ExportOutcome.Failed -> queue.events.tryEmit(BurnInEvent(job.id, "${job.displayName}: ${outcome.message}"))
                    ExportOutcome.Cancelled -> Unit
                }
                queue.remove(job.id)
                cancelled.value = cancelled.value - job.id
            }
        }
    }

    /** 대기열 끝에 넣는다. 이미 들어 있으면 false. */
    suspend fun add(jobId: Long, mode: SubtitleMode): Boolean = queue.add(jobId, mode).also { wakeUp.trySend(Unit) }

    /** 만드는 중이면 멈추고, 기다리는 중이면 대기열에서 뺀다. */
    suspend fun cancel(jobId: Long) {
        if (queue.progress.value?.first == jobId) cancelled.value = cancelled.value + jobId else queue.remove(jobId)
    }
}
