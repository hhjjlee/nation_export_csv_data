package com.subtitlemaker.app.convert

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.subtitlemaker.app.app
import com.subtitlemaker.app.audio.FfmpegAudio
import com.subtitlemaker.app.export.ExportOutcome
import com.subtitlemaker.app.export.runCancellable
import com.subtitlemaker.app.pipeline.Notifications
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 끝난 변환 하나(도구 화면의 "최근 결과"). */
data class ConvertResult(val task: ConvertTask, val saved: Uri?, val mime: String?, val error: String?)

/**
 * 형식 변환·소리만 꺼내기·선명하게 키우기·재생용 MP4를 하나씩 차례로 한다(앱을 닫아도 계속).
 * 맡긴 것은 files/convert/<번호>.json으로 남아, 시스템이 멈춰도 나중에 이어서 한다.
 */
class ConvertQueue(private val context: Context) {
    private val dir = File(context.filesDir, "convert").apply { mkdirs() }

    val tasks = MutableStateFlow(load())

    /** 지금 돌고 있는 것들: 번호 → 진행(0~1). 여러 개를 함께 할 수 있다. */
    val progress = MutableStateFlow<Map<Long, Float>>(emptyMap())
    /** 돌고 있는 것마다 자세한 상태(단계·구간·속도·남은 시간). */
    val detail = MutableStateFlow<Map<Long, ConvertDetail>>(emptyMap())

    private val prefs = context.getSharedPreferences("convert", Context.MODE_PRIVATE)
    /** 함께 변환할 수(1~[ConvertPlan.MAX]). 바꾸면 돌고 있는 대기열에도 바로 반영된다. */
    val parallel = MutableStateFlow(ConvertPlan.clamp(prefs.getInt("parallel", ConvertPlan.DEFAULT)))

    fun setParallel(n: Int) {
        val v = ConvertPlan.clamp(n)
        parallel.value = v
        prefs.edit().putInt("parallel", v).apply()
    }

    internal fun setProgress(id: Long, p: Float) = progress.update { it + (id to p) }
    internal fun setDetail(id: Long, d: ConvertDetail) = detail.update { it + (id to d) }
    internal fun clearRun(id: Long) {
        progress.update { it - id }
        detail.update { it - id }
    }

    val results = MutableStateFlow<List<ConvertResult>>(emptyList())
    val events = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private fun load(): List<ConvertTask> =
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { f -> runCatching { ConvertTask.decode(f.readText()) }.getOrElse { f.delete(); null } }
            .sortedBy { it.id }

    @Synchronized
    fun enqueue(task: ConvertTask) {
        if (task.kind == ConvertKind.PLAYABLE && tasks.value.any { it.kind == ConvertKind.PLAYABLE && it.jobId == task.jobId }) return
        File(dir, "${task.id}.json").writeText(task.encode())
        tasks.value = tasks.value + task
        kick()
    }

    fun enqueueAll(list: List<ConvertTask>) = list.forEach(::enqueue)

    @Synchronized
    fun cancel(id: Long) {
        File(dir, "$id.json").delete()
        tasks.value = tasks.value.filterNot { it.id == id }
    }

    fun cancelAll() = tasks.value.forEach { cancel(it.id) }

    fun playablePending(jobId: Long) = tasks.value.any { it.kind == ConvertKind.PLAYABLE && it.jobId == jobId }

    internal fun finished(r: ConvertResult) {
        results.value = (listOf(r) + results.value).take(20)
    }

    fun clearResults() {
        results.value = emptyList()
    }

    fun kick() {
        val request = OneTimeWorkRequestBuilder<ConvertWorker>().addTag("convert").build()
        WorkManager.getInstance(context).enqueueUniqueWork(QUEUE, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    companion object {
        private const val QUEUE = "convert-queue"
        private var lastId = 0L

        /** 겹치지 않는 번호. */
        @Synchronized
        fun newId(): Long {
            lastId = maxOf(lastId + 1, System.currentTimeMillis())
            return lastId
        }

        fun displayName(context: Context, uri: Uri): String =
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "video"
    }
}

class ConvertWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val queue = applicationContext.app.converts
        try {
            try {
                setForeground(ConvertNotifications.foreground(applicationContext, "변환 준비 중", 0f, 0))
            } catch (_: IllegalStateException) {
                // 백그라운드에서는 포그라운드 시작이 막힐 수 있다. 그래도 한다.
            }
            coroutineScope {
                val notify = launch {
                    while (true) {
                        delay(1000)
                        ConvertNotifications.update(applicationContext, queue.tasks.value, queue.progress.value, queue.detail.value)
                    }
                }
                // 설정한 수만큼 함께 돌린다. 하나가 끝나면 다음 것을 그 자리에 넣는다.
                val running = HashMap<Long, kotlinx.coroutines.Job>()
                while (true) {
                    running.entries.removeAll { !it.value.isActive }
                    ConvertPlan.next(queue.tasks.value, running.keys, queue.parallel.value).forEach { t ->
                        queue.setProgress(t.id, 0f)
                        running[t.id] = launch { make(queue, t) }
                    }
                    if (running.isEmpty()) break
                    delay(300)
                }
                notify.cancel()
            }
        } finally {
            queue.progress.value = emptyMap()
            queue.detail.value = emptyMap()
            ConvertNotifications.clear(applicationContext)
        }
        return Result.success()
    }

    private suspend fun make(queue: ConvertQueue, task: ConvertTask) {
        val outcome = try {
            runCancellable(cancelled = { queue.tasks.first { list -> list.none { it.id == task.id } } }) {
                run(task) { p -> queue.setProgress(task.id, p) }
            }
        } finally {
            queue.cancel(task.id)
            queue.clearRun(task.id)
        }
        val result = when (outcome) {
            is ExportOutcome.Done -> ConvertResult(task, outcome.value?.first, outcome.value?.second, null)
            is ExportOutcome.Failed -> ConvertResult(task, null, null, outcome.message)
            ExportOutcome.Cancelled -> null
        }
        if (result != null) {
            queue.finished(result)
            if (task.kind != ConvertKind.PLAYABLE || result.error != null) ConvertNotifications.result(applicationContext, result)
            queue.events.tryEmit(ConvertNotifications.message(result))
        } else {
            queue.events.tryEmit("${task.outputName()} 변환을 취소했어요.")
        }
    }

    /** 결과(저장한 곳, MIME). 재생용 MP4는 앱 안에만 두므로 null. */
    private suspend fun run(task: ConvertTask, onProgress: (Float) -> Unit): Pair<Uri, String>? {
        val ctx = applicationContext
        val queue = ctx.app.converts
        if (task.kind == ConvertKind.PLAYABLE) {
            val job = task.jobId?.let { ctx.app.store.get(it) } ?: throw IOException("작업을 찾지 못했어요.")
            PlayableCopies.ensure(ctx, job, onProgress)
            return null
        }
        val work = File(ctx.cacheDir, "convert").apply { mkdirs() }
        val uri = Uri.parse(task.input)
        val ext = task.name.substringAfterLast('.', "bin").take(5)
        val local = if (uri.scheme == "file") File(uri.path!!) else File(work, "in-${task.id}.$ext")
        val outName = task.outputName()
        val out = File(work, "out-${task.id}.${outName.substringAfterLast('.')}")
        val started = System.currentTimeMillis()
        fun elapsed() = System.currentTimeMillis() - started
        try {
            if (uri.scheme != "file") {
                queue.setDetail(task.id, ConvertDetail(ConvertStage.COPY))
                withContext(Dispatchers.IO) {
                    copyIn(uri, local) { p ->
                        queue.setDetail(task.id, ConvertDetail(ConvertStage.COPY, elapsedMs = elapsed()))
                        onProgress(p)
                    }
                }
            }
            onProgress(0f)
            val info = FfmpegAudio.probe(local) ?: throw IOException("파일을 읽지 못했어요(지원하지 않는 형식이거나 손상).")
            val runner = FfmpegRunner(ctx)
            return when (task.kind) {
                ConvertKind.AUDIO -> {
                    if (info.audio == null) throw IOException("이 파일에는 소리가 없어요.")
                    val f = task.audio ?: AudioFormat.MP3
                    queue.setDetail(task.id, ConvertDetail(ConvertStage.CONVERT, durationUs = info.durationUs, elapsedMs = elapsed()))
                    runner.convertAudio(local, out, info, f, task.fast, onProgress)
                    queue.setDetail(task.id, ConvertDetail(ConvertStage.SAVE, elapsedMs = elapsed()))
                    withContext(Dispatchers.IO) { MediaSaver.save(ctx, out, outName, f.mime, MediaSaver.Kind.AUDIO) } to f.mime
                }
                else -> {
                    val c = task.container ?: VideoContainer.MP4
                    val up = task.upscale
                    val (w, h) = info.video?.displaySize ?: (0 to 0)
                    val target = if (up != null) Upscale.size(w, h, up) ?: throw IOException("이미 ${minOf(w, h)}p라서 ${up}p로 키울 필요가 없어요.") else null
                    val from = if (w > 0 && h > 0) "$w×$h" else null
                    val to = target?.let { "${it.first}×${it.second}" } ?: from
                    runner.convertVideo(local, out, info, VideoOptions(c, task.fast, up), { enc, n, all, snap ->
                        queue.setDetail(task.id, ConvertDetail(ConvertStage.CONVERT, enc, n, all, info.durationUs, snap, elapsed(), info.video?.fps ?: 0.0, from, to))
                    }, onProgress)
                    queue.setDetail(task.id, ConvertDetail(ConvertStage.SAVE, elapsedMs = elapsed()))
                    withContext(Dispatchers.IO) { MediaSaver.save(ctx, out, outName, c.mime, MediaSaver.Kind.VIDEO) } to c.mime
                }
            }
        } finally {
            if (uri.scheme != "file") local.delete()
            out.delete()
        }
    }

    private fun copyIn(uri: Uri, target: File, onProgress: (Float) -> Unit) {
        val total = runCatching {
            applicationContext.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        }.getOrNull() ?: 0L
        val free = target.parentFile?.usableSpace ?: Long.MAX_VALUE
        if (total > 0 && free < total * 2 + 100L * 1024 * 1024) throw IOException("저장 공간이 모자라요. (원본의 두 배쯤 필요해요)")
        val input = try {
            applicationContext.contentResolver.openInputStream(uri)
        } catch (e: java.io.FileNotFoundException) {
            throw IOException("원본 동영상을 찾을 수 없어요(지워졌거나, 옮겨졌거나, 이름이 바뀜). 다시 골라 주세요.", e)
        } ?: throw IOException("파일을 열지 못했어요(권한이 끝났을 수 있어요). 다시 골라 주세요.")
        input.use { i ->
            target.outputStream().use { o ->
                val buf = ByteArray(256 * 1024)
                var done = 0L
                while (true) {
                    if (isStopped) throw IOException("멈췄어요.")
                    val n = i.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    done += n
                    // 복사는 앞 5%로 보인다.
                    if (total > 0) onProgress(0.05f * done / total)
                }
            }
        }
    }
}

/** 변환 알림. */
object ConvertNotifications {
    private const val ID = 9_004

    fun title(t: ConvertTask) = when (t.kind) {
        ConvertKind.PLAYABLE -> "재생용 MP4 만드는 중"
        ConvertKind.AUDIO -> "소리 꺼내는 중"
        ConvertKind.UPSCALE -> "선명하게 키우는 중 (${t.upscale}p)"
        ConvertKind.VIDEO -> "${(t.container ?: VideoContainer.MP4).ext.uppercase()}로 바꾸는 중"
    } + " · " + t.name

    private fun build(context: Context, title: String, progress: Float, waiting: Int, detail: ConvertDetail? = null, extra: List<String> = emptyList()): Notification {
        val percent = (progress * 100).toInt().coerceIn(0, 100)
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, ID, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val line = (if (percent > 0) "$percent%" else "준비 중") + (detail?.short()?.let { " · $it" } ?: "") + if (waiting > 0) " · 대기 ${waiting}개" else ""
        return NotificationCompat.Builder(context, Notifications.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(line)
            // 알림을 펼치면 구간·속도·남은 시간까지 보인다.
            .apply { if (detail != null || extra.isNotEmpty()) setStyle(NotificationCompat.BigTextStyle().bigText((listOf(line) + detail?.lines().orEmpty() + extra).joinToString("\n"))) }
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply { open?.let(::setContentIntent) }
            .build()
    }

    fun foreground(context: Context, title: String, progress: Float, waiting: Int): ForegroundInfo {
        val n = build(context, title, progress, waiting)
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM -> ForegroundInfo(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> ForegroundInfo(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(ID, n)
        }
    }

    /** 돌고 있는 것이 하나면 그것을 자세히, 여러 개면 평균 진행과 하나씩 한 줄로. */
    fun update(context: Context, tasks: List<ConvertTask>, progress: Map<Long, Float>, details: Map<Long, ConvertDetail>) {
        if (!canNotify(context)) return
        val running = tasks.filter { it.id in progress }
        val first = running.firstOrNull() ?: return
        val waiting = tasks.size - running.size
        val n = if (running.size == 1) build(context, title(first), progress[first.id] ?: 0f, waiting, details[first.id])
        else {
            val average = running.map { progress[it.id] ?: 0f }.average().toFloat()
            val lines = running.map { t ->
                "${((progress[t.id] ?: 0f) * 100).toInt()}% · ${title(t)}" + (details[t.id]?.short()?.let { " · $it" } ?: "")
            }
            build(context, "동영상 ${running.size}개를 함께 변환하는 중", average, waiting, null, lines)
        }
        context.getSystemService(NotificationManager::class.java).notify(ID, n)
    }

    fun clear(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(ID)

    fun message(r: ConvertResult): String {
        val what = r.task.outputName()
        return when {
            r.error != null -> "$what 을(를) 만들지 못했어요: ${r.error}"
            r.task.kind == ConvertKind.PLAYABLE -> "재생용 MP4를 만들었어요. 이제 앱 안에서 보고 자막을 입힐 수 있어요."
            else -> "$what 을(를) ${MediaSaver.folderLabel(if (r.task.kind == ConvertKind.AUDIO) MediaSaver.Kind.AUDIO else MediaSaver.Kind.VIDEO)} 폴더에 저장했어요."
        }
    }

    fun result(context: Context, r: ConvertResult) {
        if (!canNotify(context)) return
        val code = 80_000 + (r.task.id % 10_000).toInt()
        val open = r.saved?.takeIf { it.scheme == "content" }?.let {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(it, r.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            PendingIntent.getActivity(context, code, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val n = NotificationCompat.Builder(context, Notifications.CHANNEL)
            .setSmallIcon(if (r.error == null) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(r.task.outputName())
            .setContentText(message(r))
            .setStyle(NotificationCompat.BigTextStyle())
            .setAutoCancel(true)
            .apply { open?.let(::setContentIntent) }
            .build()
        context.getSystemService(NotificationManager::class.java).notify(code, n)
    }

    private fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
}
