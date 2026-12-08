package com.subtitlemaker.app.pipeline

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import com.subtitlemaker.app.MainActivity
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage

fun Stage.labelKo(): String = when (this) {
    Stage.QUEUED -> "대기 중"
    Stage.COPYING -> "동영상 복사 중"
    Stage.EXTRACTING -> "소리 추출 중"
    Stage.TRANSCRIBING -> "받아쓰는 중"
    Stage.TRANSLATING -> "한국어로 번역 중"
    Stage.DONE -> "완료"
    Stage.FAILED -> "실패"
    Stage.CANCELLED -> "취소됨"
}

object Notifications {
    const val CHANNEL = "subtitle_jobs"
    const val EXTRA_JOB_ID = "job_id"

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "자막 만들기", NotificationManager.IMPORTANCE_LOW))
    }

    private fun progressId(jobId: Long) = 10_000 + (jobId % 10_000).toInt()
    private fun resultId(jobId: Long) = 20_000 + (jobId % 10_000).toInt()

    private fun openIntent(context: Context, jobId: Long): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_JOB_ID, jobId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, jobId.toInt(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun progressNotification(context: Context, job: Job): Notification {
        val percent = (job.progress * 100).toInt().coerceIn(0, 100)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(job.displayName)
            .setContentText(job.stage.labelKo() + if (percent > 0) " · $percent%" else "")
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent(context, job.id))
            .build()
    }

    fun foregroundInfo(context: Context, job: Job): ForegroundInfo {
        val n = progressNotification(context, job)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(progressId(job.id), n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(progressId(job.id), n)
        }
    }

    fun updateProgress(context: Context, job: Job) {
        if (job.stage in setOf(Stage.DONE, Stage.FAILED, Stage.CANCELLED) || !canNotify(context)) return
        context.getSystemService(NotificationManager::class.java).notify(progressId(job.id), progressNotification(context, job))
    }

    /** 끝났을 때 결과 알림. 진행 알림은 지운다. */
    fun showResult(context: Context, job: Job) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.cancel(progressId(job.id))
        if (!canNotify(context)) return
        val text = when (job.stage) {
            Stage.DONE -> "자막이 완성됐어요. 눌러서 확인하세요."
            Stage.FAILED -> "자막을 만들지 못했어요. 눌러서 이유를 확인하세요."
            else -> return
        }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(if (job.stage == Stage.DONE) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(job.displayName)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openIntent(context, job.id))
            .build()
        nm.notify(resultId(job.id), n)
    }

    private fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}
