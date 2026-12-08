package com.subtitlemaker.app.pipeline

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf

object JobScheduler {
    private fun name(jobId: Long) = "job-$jobId"

    /** 네트워크가 연결되면 작업을 (이어서) 실행한다. 이미 대기·실행 중이면 그대로 둔다. */
    fun enqueue(context: Context, jobId: Long) {
        val request = OneTimeWorkRequestBuilder<SubtitleWorker>()
            .setInputData(workDataOf(SubtitleWorker.KEY_JOB_ID to jobId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag("subtitle")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(name(jobId), ExistingWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context, jobId: Long) {
        WorkManager.getInstance(context).cancelUniqueWork(name(jobId))
    }
}
