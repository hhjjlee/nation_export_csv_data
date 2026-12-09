package com.subtitlemaker.app.pipeline

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

/** 자막 작업 실행 예약. 작업들은 대기열 처리기([JobQueueWorker]) 하나가 하나씩 차례로 처리한다. */
object JobScheduler {
    private const val QUEUE = "subtitle-queue"

    /**
     * 대기열 처리기를 (네트워크가 연결되면) 돌린다. 이미 돌고 있으면 그 뒤에 하나를 더 이어 붙인다:
     * 지금 처리기가 마지막 작업을 끝내고 나가는 순간 맡긴 작업도 놓치지 않기 위해서다(남은 게 없으면 바로 끝난다).
     */
    fun kick(context: Context) {
        val request = OneTimeWorkRequestBuilder<JobQueueWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag("subtitle")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(QUEUE, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    /**
     * 1.0.7 이하가 작업마다 따로 걸어 둔 실행을 멈춘다. 지금은 대기열 처리기가 작업 상태(취소·삭제)를 보고 알아서 멈추므로,
     * 부르는 쪽은 저장소에 취소를 쓰거나 작업을 지우면 된다.
     */
    fun cancelLegacy(context: Context, jobId: Long) {
        WorkManager.getInstance(context).cancelUniqueWork("job-$jobId")
    }
}
