package com.subtitlemaker.app.pipeline

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.subtitlemaker.app.app
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** 한 작업의 파이프라인을 포그라운드(dataSync)로 돌린다. 진행 상황은 저장소와 알림에 남는다. */
class SubtitleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getLong(KEY_JOB_ID, -1L)
        if (id < 0) return Result.failure()
        val app = applicationContext.app
        val job = app.store.get(id) ?: return Result.success()
        // 앱이 백그라운드일 때는 포그라운드 시작이 막힐 수 있다. 그래도 작업은 계속한다.
        try {
            setForeground(Notifications.foregroundInfo(applicationContext, job))
        } catch (_: IllegalStateException) {
        }

        val runner = PipelineRunner(app.store, AndroidPipelineEnv(applicationContext, app.settings, app.models))
        coroutineScope {
            val watcher = launch {
                app.store.observe(id).filterNotNull().conflate().collect { j ->
                    Notifications.updateProgress(applicationContext, j)
                    delay(1000)
                }
            }
            try {
                runner.run(id)
            } finally {
                watcher.cancel()
            }
        }
        app.store.get(id)?.let { Notifications.showResult(applicationContext, it) }
        return Result.success()
    }

    companion object {
        const val KEY_JOB_ID = "job_id"
    }
}
