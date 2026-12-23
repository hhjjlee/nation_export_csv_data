package com.subtitlemaker.app.convert

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 앱에 넣은 ffmpeg 프로그램(libffmpeg.so로 들어 있다)을 따로 된 프로세스로 돌린다. 진행률은 -progress 출력에서 읽고,
 * 코루틴을 취소하면 프로세스를 끝낸다. 실패하면 오류 출력의 끝부분을 사람이 읽을 말로 바꿔 [FfmpegException]으로 알린다.
 */
class FfmpegRunner(private val context: Context) {
    open class FfmpegException(message: String, val stderr: String) : IOException(message)

    /** 한동안 한 장도 만들지 못했다(하드웨어 인코더가 대답하지 않음). */
    class StalledException : FfmpegException("인코더가 대답하지 않아 멈췄어요.", "")

    private val libDir get() = context.applicationInfo.nativeLibraryDir
    private val binary get() = File(libDir, "libffmpeg.so")

    val available: Boolean get() = binary.canExecute() || binary.isFile

    /** [onStatus]: 지금 장 수·속도·위치. [stallMs] 동안 아무것도 만들지 못하면 [StalledException]. */
    suspend fun run(
        args: List<String>,
        durationUs: Long,
        onProgress: (Float) -> Unit,
        onStatus: (FfmpegSnap?) -> Unit = {},
        stallMs: Long = STALL_MS,
    ) = withContext(Dispatchers.IO) {
        if (!binary.isFile) throw IOException("변환 프로그램(ffmpeg)을 찾지 못했어요.")
        val pb = ProcessBuilder(listOf(binary.absolutePath) + args)
        pb.environment()["LD_LIBRARY_PATH"] = libDir
        pb.directory(context.cacheDir)
        val process = pb.start()
        val err = StringBuilder()
        // 오류 출력은 따로 읽는다(안 읽으면 버퍼가 차서 멈춘다). 끝부분 4KB만 남긴다.
        val errReader = thread(name = "ffmpeg-stderr") {
            runCatching {
                process.errorStream.bufferedReader().forEachLine { line ->
                    synchronized(err) {
                        err.append(line).append('\n')
                        if (err.length > 4096) err.delete(0, err.length - 4096)
                    }
                }
            }
        }
        val stall = FfmpegStall(stallMs, System.currentTimeMillis())
        val status = FfmpegStatus(durationUs)
        val stalledFlag = java.util.concurrent.atomic.AtomicBoolean(false)
        // ffmpeg는 멈춰도 진행 줄을 계속 적으므로(값만 그대로), 따로 지켜보다가 끝낸다.
        val watchdog = thread(name = "ffmpeg-watchdog") {
            try {
                while (process.isAlive) {
                    Thread.sleep(2000)
                    if (stall.stalled(System.currentTimeMillis())) {
                        stalledFlag.set(true)
                        process.destroyForcibly()
                        return@thread
                    }
                }
            } catch (_: InterruptedException) {
            }
        }
        try {
            suspendCancellableCoroutine { cont ->
                val reader = thread(name = "ffmpeg-progress") {
                    try {
                        process.inputStream.bufferedReader().forEachLine { line ->
                            stall.onLine(line, System.currentTimeMillis())
                            status.onLine(line)
                            FfmpegProgress.of(line, durationUs)?.let(onProgress)
                            if (line.startsWith("progress=")) onStatus(status.snapshot())
                        }
                        val code = process.waitFor()
                        watchdog.interrupt()
                        errReader.join(2000)
                        val tail = synchronized(err) { err.toString() }.trim()
                        if (!cont.isActive) return@thread
                        if (code == 0) cont.resume(Unit)
                        else if (stalledFlag.get()) cont.resumeWithException(StalledException())
                        else cont.resumeWithException(FfmpegException(FfmpegProgress.explain(tail.lines().takeLast(3).joinToString(" ")), tail))
                    } catch (e: Exception) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }
                cont.invokeOnCancellation {
                    watchdog.interrupt()
                    process.destroy()
                    if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
                    reader.interrupt()
                }
            }
        } finally {
            watchdog.interrupt()
            if (process.isAlive) process.destroyForcibly()
            onStatus(null)
        }
    }

    /**
     * 동영상 하나를 바꾼다: 하드웨어 인코더부터 차례로 해 보고, 만들지 못하면 다음 인코더로(소프트웨어 MPEG-4가 마지막).
     * 다시 압축할 필요가 없으면(그대로 복사) 한 번만 한다.
     */
    suspend fun convertVideo(input: File, output: File, info: MediaInfo, options: VideoOptions, onState: (encoder: String, attempt: Int, attempts: Int, snap: FfmpegSnap?) -> Unit = { _, _, _, _ -> }, onProgress: (Float) -> Unit) {
        if (info.video == null) throw IOException("이 파일에는 영상이 없어요. '소리만 꺼내기'를 써 주세요.")
        // 그대로 복사할 수 있으면 먼저 해 보고, 안 되면 다시 압축한다(하드웨어 인코더부터, 소프트웨어 MPEG-4가 마지막).
        val copyFirst = FfmpegArgs.canCopyVideo(info, options)
        // 복사를 먼저 해 봤다면 다음부터는 다시 압축(fast=false). 아니면 영상만 압축하고 소리는 되면 그대로 둔다.
        val encodeOptions = if (copyFirst) options.copy(fast = false) else options
        val attempts = (if (copyFirst) listOf(options to "copy") else emptyList()) +
            FfmpegArgs.videoEncoders(options.container).map { encodeOptions to it }
        var last: Exception? = null
        for ((i, attempt) in attempts.withIndex()) {
            val (opt, enc) = attempt
            output.delete()
            onProgress(0f)
            onState(enc, i + 1, attempts.size, null)
            try {
                run(FfmpegArgs.video(input.absolutePath, output.absolutePath, info, opt, enc), info.durationUs, onProgress, { snap -> if (snap != null) onState(enc, i + 1, attempts.size, snap) })
                if (output.length() > 0) return
                last = IOException("결과 파일이 비어 있어요.")
            } catch (e: FfmpegException) {
                last = e
            }
        }
        output.delete()
        throw last ?: IOException("동영상을 바꾸지 못했어요.")
    }

    suspend fun convertAudio(input: File, output: File, info: MediaInfo, format: AudioFormat, fast: Boolean, onProgress: (Float) -> Unit) {
        output.delete()
        try {
            run(FfmpegArgs.audio(input.absolutePath, output.absolutePath, info, format, fast), info.durationUs, onProgress)
        } catch (e: FfmpegException) {
            // 그대로 복사가 안 되는 소리였으면 다시 압축해서 한 번 더.
            if (!fast) throw e
            run(FfmpegArgs.audio(input.absolutePath, output.absolutePath, info, format, false), info.durationUs, onProgress)
        }
    }

    private companion object {
        /** 이만큼 한 장도 못 만들면 멈춘 것으로 본다(4K 소프트웨어 변환도 한 장에 몇 초면 된다). */
        const val STALL_MS = 45_000L
    }
}
