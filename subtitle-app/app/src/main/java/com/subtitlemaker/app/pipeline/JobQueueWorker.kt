package com.subtitlemaker.app.pipeline

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.subtitlemaker.app.App
import com.subtitlemaker.app.app
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.AutoBurnIn
import com.subtitlemaker.app.export.BurnInScheduler
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 맡긴 자막 작업을 [JobQueue] 순서대로 하나씩 처리한다(포그라운드 dataSync). 처리할 작업이 없으면 끝난다.
 * 그와 함께, 다른 앱에서 공유받아 임시 권한만 있는 동영상은 차례를 기다리는 동안 바로 복사해 둔다(앞 작업이 오래 걸리는 사이
 * 권한이 끊기지 않게). 작업이 취소(CANCELLED)되거나 지워지면 그 작업만 멈추고 다음으로 넘어간다.
 */
class JobQueueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    /** 지금 손대고 있는 작업(차례인 작업, 미리 복사 중인 작업). 같은 작업을 두 곳에서 동시에 잡지 않게 한다. */
    private val busy = MutableStateFlow<Set<Long>>(emptySet())

    /** 진행 알림에 보여 줄 작업. */
    private val shown = MutableStateFlow<Long?>(null)

    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val runner = PipelineRunner(app.store, AndroidPipelineEnv(applicationContext, app.settings, app.models))
        Notifications.clearLegacyProgress(applicationContext)
        try {
            coroutineScope {
                val copier = launch { copyAheadLoop(app, runner) }
                val notifier = launch { notifyLoop(app) }
                runLoop(app, runner)
                copier.cancel()
                notifier.cancel()
            }
        } finally {
            Notifications.clearProgress(applicationContext)
        }
        return Result.success()
    }

    private suspend fun runLoop(app: App, runner: PipelineRunner) {
        // 처리한 뒤에도 끝나지 않은 작업(예: 저장 실패)은 이번 차례에서 다시 집지 않는다(무한 반복 방지).
        val skip = mutableSetOf<Long>()
        while (true) {
            val order = JobQueue.order(app.store.observeAll().first()).filterNot { it.id in skip }
            if (order.isEmpty()) return
            val next = order.firstOrNull { claim(it.id) }
            if (next == null) {
                // 남은 작업을 모두 미리 복사하는 중이다: 복사가 끝나길 기다렸다가 다시 고른다.
                show(order.first().id)
                busy.first { held -> order.any { it.id !in held } }
                continue
            }
            try {
                show(next.id)
                guard(app, next.id) { runner.run(next.id) }
            } finally {
                release(next.id)
            }
            val after = app.store.get(next.id)
            if (after != null && after.stage in JobQueue.ACTIVE) skip += next.id
            after?.let {
                Notifications.showResult(applicationContext, it)
                queueBurnIn(app, it)
            }
        }
    }

    /** 설정에서 켜 두었으면, 방금 자막이 완성된 작업의 자막 입힌 동영상 만들기를 이어서 맡긴다(이미 맡겨져 있으면 그대로 둔다). */
    private suspend fun queueBurnIn(app: App, job: Job) {
        val settings = app.settings.settings.first()
        if (!AutoBurnIn.shouldQueue(settings.autoBurnIn, job.stage, app.store.segments(job.id).size)) return
        if (app.burnIns.add(job.id, settings.defaultMode)) BurnInScheduler.kick(applicationContext)
    }

    /** 임시 권한만 있는 대기 작업의 동영상을 들어오는 대로 복사해 둔다(작업마다 한 번). */
    private suspend fun copyAheadLoop(app: App, runner: PipelineRunner) {
        val tried = mutableSetOf<Long>()
        app.store.observeAll().collect { jobs ->
            for (job in JobQueue.order(jobs)) {
                if (job.stage != Stage.QUEUED || job.videoPath != null || job.id in tried) continue
                if (hasLastingAccess(job.sourceUri)) {
                    tried += job.id // 차례가 오면 그때 복사한다. 다시 물어보지 않는다.
                    continue
                }
                if (!claim(job.id)) continue
                tried += job.id
                try {
                    guard(app, job.id) { runner.copyAhead(job.id) }
                } finally {
                    release(job.id)
                }
                app.store.get(job.id)?.takeIf { it.stage == Stage.FAILED }?.let { Notifications.showResult(applicationContext, it) }
            }
        }
    }

    /** 앱 안에서 고른 파일처럼 오래 읽을 수 있는 권한이 있으면, 차례가 올 때 복사해도 된다(저장 공간을 미리 쓰지 않게). */
    private fun hasLastingAccess(source: String): Boolean = runCatching {
        val uri = Uri.parse(source)
        uri.scheme == "file" || applicationContext.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    }.getOrDefault(false)

    private fun claim(id: Long): Boolean {
        while (true) {
            val held = busy.value
            if (id in held) return false
            if (busy.compareAndSet(held, held + id)) return true
        }
    }

    private fun release(id: Long) = busy.update { it - id }

    private suspend fun show(jobId: Long) {
        shown.value = jobId
        val app = applicationContext.app
        val job = app.store.get(jobId) ?: return
        val waiting = JobQueue.order(app.store.observeAll().first()).count { it.id != jobId }
        // 앱이 백그라운드일 때는 포그라운드 시작이 막힐 수 있다. 그래도 작업은 계속한다.
        try {
            setForeground(Notifications.foregroundInfo(applicationContext, job, waiting))
        } catch (_: IllegalStateException) {
        }
    }

    /** 진행 알림(대기열에 하나)을 1초에 한 번까지만 고친다. */
    private suspend fun notifyLoop(app: App) {
        combine(app.store.observeAll(), shown) { jobs, id -> jobs to id }.conflate().collect { (jobs, id) ->
            val job = jobs.firstOrNull { it.id == id }
            if (job != null) Notifications.updateProgress(applicationContext, job, JobQueue.order(jobs).count { it.id != job.id })
            delay(1000)
        }
    }

    /** [block]을 돌리되, 그 작업이 취소되거나 지워지면 그것만 멈춘다. */
    private suspend fun guard(app: App, id: Long, block: suspend () -> Unit) = coroutineScope {
        val work = launch { block() }
        val stop = launch {
            app.store.observe(id).first { it == null || it.stage == Stage.CANCELLED }
            work.cancel()
        }
        work.join()
        stop.cancel()
    }
}
