package com.subtitlemaker.desktop.pipeline

import com.subtitlemaker.app.data.ErrorKind
import com.subtitlemaker.app.data.JobStore
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.pipeline.JobQueue
import com.subtitlemaker.app.pipeline.PipelineRunner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 맡긴 자막 작업을 하나씩 차례로 처리한다(휴대폰 앱과 같은 순서: 하다 멈춘 것 먼저, 그다음 맡긴 순서).
 * 프로그램이 처리 중에 꺼졌으면 다음 실행 때 그 작업부터 이어서 한다(끝난 단계는 저장소에 남아 있다).
 * [pipeline]은 보통 [PipelineRunner.run], [onFinished]는 한 작업을 마칠 때마다(성공·실패 모두) 불린다.
 */
class JobRunner(
    private val store: JobStore,
    private val scope: CoroutineScope,
    private val pipeline: suspend (Long) -> Unit,
    private val onFinished: suspend (Long) -> Unit,
) {
    private val wakeUp = Channel<Unit>(Channel.CONFLATED)
    private var loop: Job? = null

    @Volatile
    private var current: Pair<Long, Job>? = null

    fun start() {
        if (loop != null) return
        loop = scope.launch {
            while (isActive) {
                val next = JobQueue.next(store.observeAll().first())
                if (next == null) {
                    wakeUp.receive()
                    continue
                }
                val id = next.id
                val work = launch { runOne(id) }
                current = id to work
                try {
                    work.join()
                } finally {
                    current = null
                }
                try {
                    onFinished(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    /** 새 작업을 넣었거나 상태를 바꾼 뒤 부른다. */
    fun wake() {
        wakeUp.trySend(Unit)
    }

    /**
     * 대기 중이거나 처리 중인 작업을 멈춘다(끝난 부분은 남는다). 처리 중이면 그 처리가 실제로 멈출 때까지 기다린 뒤
     * 멈춤을 다시 확정한다: 멈추는 사이 파이프라인이 단계를 덮어써(예: '대기 중'으로) 작업이 저절로 재시작되는 것을 막는다.
     */
    suspend fun cancel(id: Long) {
        store.update(id) { if (it.stage in JobQueue.ACTIVE) it.copy(stage = Stage.CANCELLED, progress = 0f) else it }
        current?.takeIf { it.first == id }?.second?.cancelAndJoin()
        store.update(id) { if (it.stage == Stage.DONE || it.stage == Stage.FAILED) it else it.copy(stage = Stage.CANCELLED, progress = 0f) }
        wake()
    }

    /** 실패했거나 멈춘 작업을 다시 줄 세운다. 끝난 단계는 건너뛰고 이어서 한다. */
    suspend fun retry(id: Long) {
        store.update(id) { if (it.stage == Stage.FAILED || it.stage == Stage.CANCELLED) it.copy(stage = Stage.QUEUED, progress = 0f, errorKind = null, errorMessage = null) else it }
        wake()
    }

    fun isRunning(id: Long): Boolean = current?.first == id

    /** 지금 처리 중인 작업이 있는지. */
    fun isBusy(): Boolean = current != null

    private suspend fun runOne(id: Long) {
        try {
            pipeline(id)
        } catch (e: CancellationException) {
            // 사용자가 멈췄으면 cancel()이 CANCELLED로, 프로그램을 닫는 중이면 PipelineRunner가 대기 중으로 적어 두었다
            // (다음 실행 때 이어서 한다). 여기서 실패로 바꾸지 않는다.
            return
        } catch (e: Exception) {
            // PipelineRunner는 오류를 스스로 기록하지만, 그 밖의 뜻밖의 오류로 대기열이 멈추지 않게 한다.
            store.update(id) { it.copy(stage = Stage.FAILED, errorKind = ErrorKind.UNKNOWN, errorMessage = e.message ?: e.javaClass.simpleName) }
        }
        // 어떤 이유로든 처리 중 상태로 남으면 같은 작업을 끝없이 다시 집지 않게 실패로 둔다.
        store.update(id) { if (it.stage in JobQueue.ACTIVE) it.copy(stage = Stage.FAILED, errorKind = it.errorKind ?: ErrorKind.UNKNOWN) else it }
    }
}
