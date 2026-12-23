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
import com.subtitlemaker.app.convert.ConvertKind
import com.subtitlemaker.app.convert.ConvertQueue
import com.subtitlemaker.app.convert.ConvertTask
import com.subtitlemaker.app.convert.PlayableCopies
import com.subtitlemaker.app.export.BurnInScheduler
import com.subtitlemaker.app.export.SrtExporter
import com.subtitlemaker.app.export.SrtFileName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 맡긴 자막 작업을 [JobQueue] 순서대로, 설정한 수만큼 함께 처리한다(포그라운드 dataSync). 처리할 작업이 없으면 끝난다.
 * 그와 함께, 다른 앱에서 공유받아 임시 권한만 있는 동영상은 차례를 기다리는 동안 바로 복사해 둔다(앞 작업이 오래 걸리는 사이
 * 권한이 끊기지 않게). 작업이 취소(CANCELLED)되거나 지워지면 그 작업만 멈추고 다음으로 넘어간다.
 */
class JobQueueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private companion object {
        /** 작업마다 인터넷 끊김으로 저절로 다시 맡긴 횟수(앱이 떠 있는 동안). */
        val resumes = java.util.concurrent.ConcurrentHashMap<Long, Int>()
    }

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

    /**
     * 설정한 수만큼 작업을 함께 처리한다. 하나가 끝나거나(완료·실패·취소) 새 작업이 들어오면 빈 칸을 채운다.
     * 폰 안에서 받아쓰기는 늘 하나씩([JobQueue.limit]).
     */
    private suspend fun runLoop(app: App, runner: PipelineRunner) = coroutineScope {
        // 처리한 뒤에도 끝나지 않은 작업(예: 저장 실패)은 이번 차례에서 다시 집지 않는다(무한 반복 방지).
        val skip = mutableSetOf<Long>()
        val running = mutableSetOf<Long>()
        val finished = Channel<Long>(Channel.UNLIMITED)
        while (true) {
            val settings = app.settings.settings.first()
            val limit = JobQueue.limit(settings.parallelJobs, settings.transcriber)
            val jobs = app.store.observeAll().first()
            for (next in JobQueue.startable(jobs, running, limit, skip)) {
                // 미리 복사 중인 작업은 복사가 끝나면 다음 차례에 집는다.
                if (!claim(next.id)) continue
                running += next.id
                launch {
                    try {
                        guard(app, next.id) { runner.run(next.id) }
                    } finally {
                        release(next.id)
                        finished.send(next.id)
                    }
                }
            }
            val left = JobQueue.order(jobs).filterNot { it.id in skip || it.id in running }
            if (running.isEmpty() && left.isEmpty()) return@coroutineScope
            show(running.minByOrNull { id -> JobQueue.order(jobs).indexOfFirst { it.id == id }.let { if (it < 0) Int.MAX_VALUE else it } } ?: left.first().id, running)
            // 하나가 끝나길 기다린다. 새로 맡긴 작업·복사가 끝난 작업·설정 변경도 잡도록 잠깐씩 다시 살핀다.
            val done = withTimeoutOrNull(2000) { finished.receive() } ?: continue
            running -= done
            val after = app.store.get(done)
            if (after != null && after.stage in JobQueue.ACTIVE) skip += done
            after?.let {
                if (resumeLater(app, it)) {
                    // 이번 처리기에서는 다시 집지 않는다: 연결을 기다리는 다음 처리기가 맡는다.
                    skip += done
                    return@let
                }
                Notifications.showResult(applicationContext, it)
                // WMV 등 앱 안 플레이어가 못 여는 형식이면 재생용 MP4를 미리 만들어 둔다.
                if (it.stage == Stage.DONE && PlayableCopies.needsConversion(it)) {
                    app.converts.enqueue(ConvertTask(ConvertQueue.newId(), ConvertKind.PLAYABLE, it.sourceUri, it.displayName, jobId = it.id))
                }
                autoSaveSrt(app, it)
                queueBurnIn(app, it)
            }
        }
    }

    /**
     * 인터넷이 끊겨 실패했으면 실패로 끝내지 않고 다시 대기열에 넣는다. 다음 처리기는 연결이 돌아와야 시작하고([JobScheduler.kick]),
     * 끝난 부분부터 이어서 한다. 같은 작업은 [AutoResume.MAX_TRIES]번까지만(그 뒤에는 평소처럼 실패를 알린다).
     */
    private suspend fun resumeLater(app: App, job: Job): Boolean {
        if (job.stage == Stage.DONE) resumes.remove(job.id)
        val tries = resumes[job.id] ?: 0
        if (!AutoResume.shouldResume(job.stage, job.errorKind, tries)) {
            if (job.stage == Stage.FAILED) resumes.remove(job.id)
            return false
        }
        resumes[job.id] = tries + 1
        app.store.update(job.id) { j ->
            if (j.stage == Stage.FAILED) j.copy(stage = Stage.QUEUED, errorKind = null, errorMessage = null) else j
        }
        JobScheduler.kick(applicationContext)
        return true
    }

    /** 설정에서 폴더를 골라 두었으면, 방금 완성된 자막을 그 폴더에 SRT로 저장한다(기본 자막 종류로). 실패해도 작업은 그대로. */
    private suspend fun autoSaveSrt(app: App, job: Job) {
        val settings = app.settings.settings.first()
        val folder = settings.autoSrtFolder ?: return
        val segments = app.store.segments(job.id)
        if (!AutoBurnIn.shouldQueue(true, job.stage, segments.size)) return
        try {
            val name = SrtFileName.of(job.displayName, settings.defaultMode, settings.fileNames)
            SrtExporter(applicationContext).writeInto(Uri.parse(folder), name, segments, settings.defaultMode)
            app.outputs.srtSaved(job.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 폴더 권한이 사라졌거나 폴더가 지워졌다: 설정 화면에서 다시 고르면 된다.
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

    /** 지금 함께 처리 중인 작업. 진행 알림에 "외 N개"로 보여 준다. */
    private val together = MutableStateFlow<Set<Long>>(emptySet())

    private suspend fun show(jobId: Long, running: Set<Long> = setOf(jobId)) {
        if (shown.value == jobId && together.value == running) return
        shown.value = jobId
        together.value = running.toSet()
        val app = applicationContext.app
        val job = app.store.get(jobId) ?: return
        val waiting = JobQueue.order(app.store.observeAll().first()).count { it.id != jobId && it.id !in running }
        // 앱이 백그라운드일 때는 포그라운드 시작이 막힐 수 있다. 그래도 작업은 계속한다.
        try {
            setForeground(Notifications.foregroundInfo(applicationContext, job, waiting, (running - jobId).size))
        } catch (_: IllegalStateException) {
        }
    }

    /** 진행 알림(대기열에 하나)을 1초에 한 번까지만 고친다. */
    private suspend fun notifyLoop(app: App) {
        combine(app.store.observeAll(), shown, together) { jobs, id, all -> Triple(jobs, id, all) }.conflate().collect { (jobs, id, all) ->
            val job = jobs.firstOrNull { it.id == id }
            if (job != null) {
                Notifications.updateProgress(applicationContext, job, JobQueue.order(jobs).count { it.id != job.id && it.id !in all }, (all - job.id).size)
            }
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
