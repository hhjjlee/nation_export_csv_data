package com.subtitlemaker.desktop

import com.subtitlemaker.app.audio.PcmCache
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.AutoBurnIn
import com.subtitlemaker.app.export.BurnInQueue
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.pipeline.JobQueue
import com.subtitlemaker.app.pipeline.JobRestart
import com.subtitlemaker.app.pipeline.PipelineRunner
import com.subtitlemaker.app.sync.SpeechEnvelope
import com.subtitlemaker.desktop.burn.BurnIn
import com.subtitlemaker.desktop.burn.BurnInService
import com.subtitlemaker.desktop.burn.Outputs
import com.subtitlemaker.desktop.ffmpeg.ChildProcesses
import com.subtitlemaker.desktop.ffmpeg.Ffmpeg
import com.subtitlemaker.desktop.ffmpeg.FfmpegAudio
import com.subtitlemaker.desktop.ffmpeg.FfmpegTools
import com.subtitlemaker.desktop.pipeline.DesktopPipelineEnv
import com.subtitlemaker.desktop.pipeline.FfmpegMissingException
import com.subtitlemaker.desktop.pipeline.JobRunner
import com.subtitlemaker.desktop.settings.DesktopSettings
import com.subtitlemaker.desktop.settings.SecretBox
import com.subtitlemaker.desktop.store.JsonJobStore
import com.subtitlemaker.desktop.ui.EditorController
import com.subtitlemaker.desktop.ui.EnvelopeSource
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 프로그램 전체가 함께 쓰는 것들을 한곳에서 만들고 잇는다. 만들기만 하고, [start]해야 처리를 시작한다. */
class AppContainer(
    val dirs: AppDirs = AppDirs.default(),
    private val findTools: () -> FfmpegTools? = { Ffmpeg.locate() },
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = DesktopSettings(dirs.settingsFile, SecretBox.forThisComputer(dirs.root))
    val store = JsonJobStore(dirs.jobs)
    val outputs = Outputs()

    @Volatile
    private var found: FfmpegTools? = null

    /** ffmpeg. 처음 쓸 때 찾고, 못 찾으면 다음에 다시 찾는다. */
    fun tools(): FfmpegTools? = found ?: findTools().also { found = it }

    val env = DesktopPipelineEnv(dirs, settings, ::tools)
    private val pipeline = PipelineRunner(store, env)
    val runner = JobRunner(store, scope, pipeline::run, ::onFinished)
    val burn = BurnInService(BurnInQueue(dirs.burnQueueFile), store, scope) { job, segments, mode, progress ->
        val ffmpeg = tools() ?: throw FfmpegMissingException()
        val out = outputs.video(job.sourceUri, job.displayName, settings.desktop.value.outputDir)
        BurnIn(ffmpeg, dirs.work).make(File(job.videoPath ?: job.sourceUri), segments, mode, out, progress)
    }

    /** 화면 아래에 잠깐 띄울 알림. */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 16)

    fun start() {
        runner.start()
        burn.start()
    }

    /** 지금 자막을 만들거나 자막 입힌 동영상을 만드는 중인지(창을 닫기 전에 물어볼지 정한다). */
    fun isWorking(): Boolean = runner.isBusy() || burn.queue.progress.value != null

    /**
     * 프로그램을 닫을 때 부른다. 하던 일을 멈추고(자막 작업은 '대기 중'으로 돌아가 다음에 켜면 이어서 한다) 띄워 둔 ffmpeg를
     * 모두 끝낸다. 이렇게 하지 않으면 Windows에서는 창을 닫은 뒤에도 ffmpeg가 뒤에서 계속 돈다.
     * 멈추는 데 [timeoutMs]보다 오래 걸리면 기다리지 않고 ffmpeg만 끝낸다.
     */
    fun shutdown(timeoutMs: Long = 3000) {
        try {
            runBlocking { withTimeoutOrNull(timeoutMs) { scope.coroutineContext.job.cancelAndJoin() } }
        } finally {
            ChildProcesses.killAll()
        }
    }

    /**
     * 동영상들을 대기열에 넣는다. 폴더를 넣으면 그 안(바로 아래)의 동영상 파일만 넣고, 파일을 직접 넣으면 확장자와 상관없이
     * 넣는다(열 수 있는지는 ffmpeg가 판단한다). 넣은 개수를 돌려준다.
     */
    suspend fun addFiles(files: List<File>): Int {
        val picked = files.flatMap { f ->
            when {
                f.isDirectory -> f.listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in VIDEO_EXTENSIONS }.sortedBy { it.name.lowercase() }
                f.isFile -> listOf(f)
                else -> emptyList()
            }
        }.distinctBy { it.absolutePath }
        for (f in picked) store.create(f.name, f.absolutePath)
        if (picked.isNotEmpty()) runner.wake()
        return picked.size
    }

    /** 한 작업을 마칠 때마다 불린다. 완성됐으면 설정대로 SRT를 저장하고 자막 입힌 동영상을 맡긴다. */
    suspend fun onFinished(id: Long) {
        val job = store.get(id) ?: return
        if (job.stage != Stage.DONE) return
        val segments = store.segments(id)
        val s = settings.current()
        if (settings.desktop.value.autoSaveSrt && segments.isNotEmpty()) {
            try {
                val file = saveSrt(id, s.defaultMode)
                messages.tryEmit("자막을 저장했어요: ${file.name}")
            } catch (e: Exception) {
                messages.tryEmit("${job.displayName}: SRT를 저장하지 못했어요(${e.message})")
            }
        }
        if (AutoBurnIn.shouldQueue(s.autoBurnIn, job.stage, segments.size)) burn.add(id, s.defaultMode)
    }

    suspend fun saveSrt(id: Long, mode: SubtitleMode): File = withContext(Dispatchers.IO) {
        val job = store.get(id) ?: throw FileNotFoundException("작업이 없어요.")
        val out = outputs.srt(job.sourceUri, job.displayName, mode, settings.desktop.value.outputDir)
        Outputs.writeSrt(out, store.segments(id), mode)
        out
    }

    /** 작업을 멈추고(처리 중이면) 작업과 그 작업이 쓰던 파일을 지운다. 만든 SRT·동영상은 남긴다. */
    suspend fun delete(id: Long) {
        if (store.get(id)?.stage in JobQueue.ACTIVE) runner.cancel(id)
        burn.cancel(id)
        withContext(NonCancellable + Dispatchers.IO) { env.deleteJobFiles(id) }
        store.delete(id)
    }

    /** 받아쓰기부터 처음부터 다시 한다. */
    suspend fun restart(id: Long) {
        if (store.get(id)?.stage in JobQueue.ACTIVE) runner.cancel(id)
        JobRestart.restart(store, id)
        withContext(Dispatchers.IO) { env.deleteJobFiles(id) }
        runner.wake()
    }

    fun editor(jobId: Long): EditorController = EditorController(jobId, store, dirs.syncFiles, scope, envelopeSource(jobId))

    /**
     * 자동 맞추기에 쓸 소리 크기의 흐름. 남겨 둔 것이 없으면 원본에서 소리를 임시로 다시 꺼내 잰 뒤 남겨 둔다
     * (자막 만들기가 쓰는 소리 파일은 건드리지 않는다).
     */
    private fun envelopeSource(jobId: Long): EnvelopeSource = { progress ->
        val job = store.get(jobId) ?: throw FileNotFoundException("작업이 없어요.")
        val video = File(job.videoPath ?: job.sourceUri).takeIf { it.isFile } ?: throw FileNotFoundException(job.sourceUri)
        val ffmpeg = tools() ?: throw FfmpegMissingException()
        val scratch = File(dirs.work, "sync-$jobId.pcm")
        try {
            val pcm = FfmpegAudio(ffmpeg).extract(video, scratch, onProgress = { p -> progress("동영상에서 소리를 다시 꺼내는 중…", p * 0.8f) })
            val envelope = withContext(Dispatchers.Default) {
                SpeechEnvelope.of(pcm) { p ->
                    ensureActive()
                    progress("말소리를 찾는 중…", 0.8f + p * 0.2f)
                }
            }
            withContext(Dispatchers.IO) { dirs.syncFiles.saveEnvelope(jobId, envelope) }
            envelope
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { PcmCache.clear(scratch) }
        }
    }

    companion object {
        val VIDEO_EXTENSIONS = setOf(
            "mp4", "m4v", "mkv", "avi", "mov", "wmv", "flv", "webm", "ts", "m2ts", "mts", "mpg", "mpeg", "vob", "3gp", "ogv", "rm", "rmvb", "asf", "divx",
        )
    }
}
