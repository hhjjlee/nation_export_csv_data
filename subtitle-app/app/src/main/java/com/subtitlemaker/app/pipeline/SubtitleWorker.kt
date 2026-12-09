package com.subtitlemaker.app.pipeline

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * 1.0.7 이하가 작업마다 걸어 둔 실행(업데이트 전에 남아 있던 것). 이제는 작업을 하나씩 차례로 처리하는
 * 대기열 처리기([JobQueueWorker])를 깨우기만 한다.
 */
class SubtitleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        JobScheduler.kick(applicationContext)
        return Result.success()
    }
}
