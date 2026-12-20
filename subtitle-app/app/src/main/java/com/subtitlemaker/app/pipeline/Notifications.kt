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
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import com.subtitlemaker.app.MainActivity
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.BurnInCancelReceiver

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

/**
 * 알림. 자막 작업과 자막 입힌 동영상 만들기는 각각 하나씩 차례로 처리하므로, 진행 알림은 대기열마다 하나만 띄우고
 * (지금 처리하는 작업과 남은 수), 끝난 결과는 작업마다 따로 알린다.
 */
object Notifications {
    const val CHANNEL = "subtitle_jobs"
    const val EXTRA_JOB_ID = "job_id"
    private const val QUEUE_ID = 9_001
    private const val BURN_IN_ID = 9_002
    private const val CUT_ID = 9_003

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "자막 만들기", NotificationManager.IMPORTANCE_LOW))
    }

    private fun resultId(jobId: Long) = 20_000 + (jobId % 10_000).toInt()
    private fun burnInResultId(jobId: Long) = 30_000 + (jobId % 10_000).toInt()
    private fun editResultId(jobId: Long) = 40_000 + (jobId % 10_000).toInt()

    private fun openIntent(context: Context, jobId: Long): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_JOB_ID, jobId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, jobId.toInt(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun waitingSuffix(waiting: Int) = if (waiting > 0) " · 대기 ${waiting}개" else ""

    /** [others]: [job]과 함께 지금 만들고 있는 다른 작업 수. */
    private fun progressNotification(context: Context, job: Job, waiting: Int, others: Int = 0): Notification {
        val percent = (job.progress * 100).toInt().coerceIn(0, 100)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(if (others > 0) "${job.displayName} 외 ${others}개 함께 만드는 중" else job.displayName)
            .setContentText(job.stage.labelKo() + (if (percent > 0) " · $percent%" else "") + waitingSuffix(waiting))
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent(context, job.id))
            .build()
    }

    fun foregroundInfo(context: Context, job: Job, waiting: Int, others: Int = 0): ForegroundInfo {
        val n = progressNotification(context, job, waiting, others)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(QUEUE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(QUEUE_ID, n)
        }
    }

    fun updateProgress(context: Context, job: Job, waiting: Int, others: Int = 0) {
        if (job.stage in setOf(Stage.DONE, Stage.FAILED, Stage.CANCELLED) || !canNotify(context)) return
        context.getSystemService(NotificationManager::class.java).notify(QUEUE_ID, progressNotification(context, job, waiting, others))
    }

    /** 1.0.7 이하가 작업마다 띄우던 진행 알림(10000번대)이 업데이트 중에 멈춰 남아 있으면 지운다. */
    fun clearLegacyProgress(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        try {
            nm.activeNotifications.filter { it.id in 10_000 until 20_000 }.forEach { nm.cancel(it.id) }
        } catch (_: Exception) {
        }
    }

    /** 대기열 처리기가 끝날 때 진행 알림을 지운다. */
    fun clearProgress(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(QUEUE_ID)

    /** 끝났을 때 결과 알림. */
    fun showResult(context: Context, job: Job) {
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
        context.getSystemService(NotificationManager::class.java).notify(resultId(job.id), n)
    }

    // ---- 자막 입힌 동영상·편집한 동영상 만들기([edit]: 편집한 동영상이다) ----

    private fun videoName(edit: Boolean) = if (edit) "편집한 동영상" else "자막 입힌 동영상"

    private fun burnInNotification(context: Context, job: Job, progress: Float, waiting: Int, edit: Boolean): Notification {
        val percent = (progress * 100).toInt().coerceIn(0, 100)
        val cancel = PendingIntent.getBroadcast(
            context,
            job.id.toInt(),
            Intent(context, BurnInCancelReceiver::class.java).setAction(BurnInCancelReceiver.ACTION).putExtra(EXTRA_JOB_ID, job.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(job.displayName)
            .setContentText("${videoName(edit)} 만드는 중" + (if (percent > 0) " · $percent%" else "") + waitingSuffix(waiting))
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent(context, job.id))
            .addAction(0, "취소", cancel)
            .build()
    }

    fun burnInForegroundInfo(context: Context, job: Job, progress: Float, waiting: Int, edit: Boolean = false): ForegroundInfo {
        val n = burnInNotification(context, job, progress, waiting, edit)
        return when {
            // 동영상 변환은 Android 15부터 "미디어 처리" 종류로 따로 허용된다.
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM ->
                ForegroundInfo(BURN_IN_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ForegroundInfo(BURN_IN_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(BURN_IN_ID, n)
        }
    }

    fun updateBurnIn(context: Context, job: Job, progress: Float, waiting: Int, edit: Boolean = false) {
        if (!canNotify(context)) return
        context.getSystemService(NotificationManager::class.java).notify(BURN_IN_ID, burnInNotification(context, job, progress, waiting, edit))
    }

    fun clearBurnIn(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(BURN_IN_ID)

    /**
     * 자막 입힌 동영상(또는 [edit]: 편집한 동영상) 결과. 저장했으면 눌러서 바로 볼 수 있게 한다(Android 10 이상, 갤러리 주소일 때).
     * 두 가지 결과는 서로 덮어쓰지 않게 따로 알린다.
     */
    fun showBurnInResult(context: Context, job: Job, saved: Uri?, error: String?, deleteOriginalPending: Boolean = false, edit: Boolean = false) {
        if (!canNotify(context)) return
        val what = videoName(edit)
        val open = if (saved != null && saved.scheme == "content") {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(saved, "video/mp4")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            val code = (if (edit) 60_000 else 50_000) + job.id.toInt()
            PendingIntent.getActivity(context, code, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        } else {
            openIntent(context, job.id)
        }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(if (saved != null) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(job.displayName)
            .setContentText(
                if (saved != null) "${what}을 갤러리의 Movies/SubtitleApp 폴더에 저장했어요." + if (deleteOriginalPending) " 앱을 열면 원본을 지울게요." else ""
                else "${what}을 만들지 못했어요: ${error ?: "알 수 없는 오류"}",
            )
            .setStyle(NotificationCompat.BigTextStyle())
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(if (edit) editResultId(job.id) else burnInResultId(job.id), n)
    }

    /** 동영상 편집기에서 맡긴 것을 만드는 중(취소 단추). */
    fun cutForegroundInfo(context: Context, title: String, progress: Float, cancel: PendingIntent): ForegroundInfo {
        val n = cutNotification(context, title, progress, cancel)
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> ForegroundInfo(CUT_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ForegroundInfo(CUT_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(CUT_ID, n)
        }
    }

    fun updateCut(context: Context, title: String, progress: Float, cancel: PendingIntent) {
        if (!canNotify(context)) return
        context.getSystemService(NotificationManager::class.java).notify(CUT_ID, cutNotification(context, title, progress, cancel))
    }

    fun clearCut(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(CUT_ID)

    private fun cutNotification(context: Context, title: String, progress: Float, cancel: PendingIntent): Notification {
        val percent = (progress * 100).toInt().coerceIn(0, 100)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText("편집한 동영상 만드는 중" + if (percent > 0) " · $percent%" else "")
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "취소", cancel)
            .build()
    }

    /** 편집기 결과. 하나만 저장했으면 눌러서 바로 본다. [code]: 알림마다 다른 번호. */
    fun showCutResult(context: Context, code: Int, title: String, saved: List<Uri>, error: String?) {
        if (!canNotify(context)) return
        val first = saved.singleOrNull()?.takeIf { it.scheme == "content" }
        val open = first?.let {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(it, "video/mp4")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            PendingIntent.getActivity(context, 70_000 + code, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val text = when {
            error == null && saved.size == 1 -> "편집한 동영상을 갤러리의 Movies/SubtitleApp 폴더에 저장했어요."
            error == null -> "동영상 ${saved.size}개를 갤러리의 Movies/SubtitleApp 폴더에 저장했어요."
            saved.isNotEmpty() -> "${saved.size}개는 저장했지만 나머지를 만들지 못했어요: $error"
            else -> "편집한 동영상을 만들지 못했어요: $error"
        }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(if (error == null) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle())
            .setAutoCancel(true)
            .apply { open?.let(::setContentIntent) }
            .build()
        context.getSystemService(NotificationManager::class.java).notify(70_000 + code, n)
    }

    private fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}
