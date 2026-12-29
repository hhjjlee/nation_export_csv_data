package com.subtitlemaker.app.cut

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.subtitlemaker.app.pipeline.Notifications
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/** 동영상 편집기에서 맡긴 것을 하나씩 차례로 만든다(화면을 나가거나 앱을 닫아도 계속). */
object CutScheduler {
    private const val QUEUE = "cut-queue"
    const val KEY_FILE = "file"

    /** 지금 만드는 것의 진행(0~1). 없으면 null. */
    val progress = MutableStateFlow<Float?>(null)

    /** 맡긴 뒤 아직 끝나지 않은 수. */
    val pending = MutableStateFlow(0)

    fun enqueue(context: Context, job: CutJob) {
        val dir = File(context.filesDir, "cut").apply { mkdirs() }
        val file = File(dir, "job-${System.currentTimeMillis()}.json").apply { writeText(job.encode()) }
        val request = OneTimeWorkRequestBuilder<CutWorker>().setInputData(workDataOf(KEY_FILE to file.absolutePath)).addTag("cut").build()
        pending.value += 1
        WorkManager.getInstance(context).enqueueUniqueWork(QUEUE, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}

class CutWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val path = inputData.getString(CutScheduler.KEY_FILE) ?: return Result.success()
        val file = File(path)
        val job = withContext(Dispatchers.IO) { runCatching { CutJob.decode(file.readText()) }.getOrNull() }
        if (job == null) {
            file.delete()
            done()
            return Result.success()
        }
        val title = job.name.substringBeforeLast('.').ifBlank { "동영상 편집" }
        val cancel = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val code = (System.currentTimeMillis() % 10_000).toInt()
        CutScheduler.progress.value = 0f
        try {
            setForeground(Notifications.cutForegroundInfo(applicationContext, title, 0f, cancel))
        } catch (_: IllegalStateException) {
            // 백그라운드에서는 포그라운드 시작이 막힐 수 있다. 그래도 만든다.
        }
        var last = 0L
        try {
            val saved = CutExporter(applicationContext).export(job) { p ->
                CutScheduler.progress.value = p
                val now = System.currentTimeMillis()
                if (now - last > 1000) {
                    last = now
                    Notifications.updateCut(applicationContext, title, p, cancel)
                }
            }
            Notifications.showCutResult(applicationContext, code, title, saved, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: CutExporter.PartialFailure) {
            Notifications.showCutResult(applicationContext, code, title, e.saved, e.cause?.message ?: e.message)
        } catch (e: Exception) {
            Notifications.showCutResult(applicationContext, code, title, emptyList(), e.message ?: "알 수 없는 오류")
        } finally {
            file.delete()
            done()
            Notifications.clearCut(applicationContext)
        }
        return Result.success()
    }

    private fun done() {
        CutScheduler.progress.value = null
        CutScheduler.pending.value = (CutScheduler.pending.value - 1).coerceAtLeast(0)
    }
}
