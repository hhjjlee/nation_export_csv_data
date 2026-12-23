package com.subtitlemaker.app.export

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.subtitlemaker.app.App
import com.subtitlemaker.app.app
import com.subtitlemaker.app.convert.PlayableCopies
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.pipeline.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 자막 입힌 동영상·편집한 동영상 만들기를 백그라운드에서 돌린다. 대기열([BurnInQueue])은 [BurnInWorker] 하나가 차례로 처리한다. */
object BurnInScheduler {
    private const val QUEUE = "burnin-queue"

    /** 처리기를 돌린다. 이미 돌고 있으면 뒤에 하나를 더 이어 붙여 방금 맡긴 것도 놓치지 않게 한다(남은 게 없으면 바로 끝난다). */
    fun kick(context: Context) {
        val request = OneTimeWorkRequestBuilder<BurnInWorker>().addTag("burnin").build()
        WorkManager.getInstance(context).enqueueUniqueWork(QUEUE, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}

/**
 * 대기열의 동영상(자막 입힌 것, 편집한 것)을 하나씩 만든다(포그라운드: 진행 알림과 취소 버튼). 화면을 나가거나 앱을 닫아도 계속한다.
 * 대기열에서 빠지면(취소) 그 동영상만 멈추고 다음으로 넘어간다. 시스템이 멈추면 대기열에 남아 나중에 처음부터 다시 만든다.
 */
class BurnInWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val queue = app.burnIns
        try {
            while (true) {
                val request = queue.peek() ?: break
                val job = app.store.get(request.jobId)
                if (job == null || job.stage != Stage.DONE) {
                    queue.remove(request.jobId)
                    continue
                }
                make(app, queue, job, request)
            }
        } finally {
            queue.progress.value = null
            Notifications.clearBurnIn(applicationContext)
        }
        return Result.success()
    }

    private suspend fun make(app: App, queue: BurnInQueue, job: Job, request: BurnInRequest) {
        // 편집한 동영상은 자막 입힌 동영상과 따로다: 작업 목록의 "자막 입힌 영상" 표시나 원본 지우기에 영향을 주지 않는다.
        val editing = request.edit != null
        queue.progress.value = job.id to 0f
        try {
            setForeground(Notifications.burnInForegroundInfo(applicationContext, job, 0f, waiting(queue, job.id), editing))
        } catch (_: IllegalStateException) {
            // 앱이 백그라운드일 때는 포그라운드 시작이 막힐 수 있다. 그래도 계속 만든다.
        }
        val outcome = coroutineScope {
            val notify = launch {
                // StateFlow라 늦게 받아도 가장 최근 값만 온다(1초에 한 번까지만 알림을 고친다).
                queue.progress.collect { p ->
                    if (p?.first == job.id) Notifications.updateBurnIn(applicationContext, job, p.second, waiting(queue, job.id), editing)
                    delay(1000)
                }
            }
            try {
                // 대기열에서 빠지면(화면·알림의 취소, 작업 삭제) 이 동영상만 멈춘다.
                runCancellable(cancelled = { queue.requests.first { list -> list.none { it.jobId == job.id } } }) {
                    val style = app.settings.settings.first().subtitleStyle
                    // 편집: 원본을 지워 자막 입힌 동영상밖에 없으면 그것을 고친다(자막은 이미 들어 있으니 또 그리지 않는다).
                    val source = job.source(app.outputs.all.value[job.id])
                    val edit = request.edit?.let { if (source.subtitlesBaked) it.copy(subtitles = false) else it }
                    // WMV 등 앱이 바로 못 여는 형식이면 먼저 재생용 MP4로 바꾼다(이미 있으면 그대로 쓴다).
                    if (!source.subtitlesBaked && PlayableCopies.needsConversion(job)) {
                        PlayableCopies.ensure(applicationContext, job) { p -> queue.progress.value = job.id to p * 0.5f }
                    }
                    val fresh = job.source(app.outputs.all.value[job.id])
                    val video = if (edit != null) fresh.uri else job.videoUri()
                    BurnInExporter(applicationContext).export(video, app.store.segments(job.id), request.mode, job.displayName, style, edit) { p ->
                        queue.progress.value = job.id to p
                    }
                }
            } finally {
                notify.cancel()
            }
        }
        // 작업 목록의 "자막 입힌 영상 있음/만들기 실패" 표시. 대기열에서 빼기 전에 남겨 표시가 비지 않게 한다.
        val deleteOriginal = !editing && app.settings.settings.first().deleteOriginalAfterBurn
        if (!editing) {
            when (outcome) {
                is ExportOutcome.Done -> {
                    app.outputs.burned(job.id, outcome.value.toString())
                    // 설정의 "원본 지우기": 확인 창은 앱 화면에서만 띄울 수 있어, 앱을 열 때 지우도록 모아 둔다.
                    if (deleteOriginal) app.pendingDeletes.add(job.id)
                }
                is ExportOutcome.Failed -> app.outputs.burnFailed(job.id, outcome.message)
                ExportOutcome.Cancelled -> {}
            }
        }
        queue.remove(job.id)
        queue.progress.value = null
        val what = if (editing) "편집한 동영상" else "자막 입힌 동영상"
        when (outcome) {
            is ExportOutcome.Done -> {
                Notifications.showBurnInResult(applicationContext, job, outcome.value, null, deleteOriginal, editing)
                queue.events.tryEmit(BurnInEvent(job.id, "${what}을 갤러리의 Movies/SubtitleApp 폴더에 저장했어요."))
            }
            is ExportOutcome.Failed -> {
                Notifications.showBurnInResult(applicationContext, job, null, outcome.message, edit = editing)
                queue.events.tryEmit(BurnInEvent(job.id, "${what}을 만들지 못했어요: ${outcome.message}"))
            }
            ExportOutcome.Cancelled -> queue.events.tryEmit(BurnInEvent(job.id, "$what 만들기를 취소했어요."))
        }
    }

    private fun waiting(queue: BurnInQueue, jobId: Long) = queue.requests.value.count { it.jobId != jobId }
}

/** 진행 알림의 "취소" 버튼: 그 동영상을 대기열에서 뺀다(만드는 중이면 멈춘다). */
class BurnInCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val id = intent.getLongExtra(Notifications.EXTRA_JOB_ID, -1L)
        if (id < 0) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                context.app.burnIns.remove(id)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION = "com.subtitlemaker.app.CANCEL_BURN_IN"
    }
}
