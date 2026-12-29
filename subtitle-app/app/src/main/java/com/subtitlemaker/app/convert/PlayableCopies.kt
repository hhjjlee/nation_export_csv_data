package com.subtitlemaker.app.convert

import android.content.Context
import com.subtitlemaker.app.audio.FfmpegAudio
import com.subtitlemaker.app.data.Job
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 앱 안 플레이어·자막 입히기가 못 여는 형식(WMV·ASF·RM 등)의 작업 동영상을 앱 안에서 볼 MP4로 바꿔 둔 것.
 * 작업마다 하나(files/playable/<작업 번호>.mp4). 작업을 지우면 함께 지운다.
 */
object PlayableCopies {
    @Volatile private var root: File? = null
    private val checked = ConcurrentHashMap<String, Boolean>()

    fun init(context: Context) {
        root = File(context.filesDir, "playable")
    }

    fun file(context: Context, jobId: Long) = File(File(context.filesDir, "playable"), "$jobId.mp4")

    /** 컨텍스트 없이 찾을 때([init] 뒤). */
    fun existing(jobId: Long): File? = root?.let { File(it, "$jobId.mp4") }?.takeIf { it.isFile && it.length() > 0 }

    /** 작업의 동영상 파일(앱 사본). 없으면 null. */
    fun sourceOf(job: Job): File? = job.videoPath?.let(::File)?.takeIf { it.isFile }

    /** 그대로는 못 보는 형식이면 true. 사본이 없거나 읽지 못하면 false(판단 못 함). 같은 파일은 한 번만 살핀다. */
    fun needsConversion(job: Job): Boolean {
        val f = sourceOf(job) ?: return false
        val key = f.absolutePath + ":" + f.length()
        return checked.getOrPut(key) { FfmpegAudio.probe(f)?.let(Playability::needsConversion) ?: false }
    }

    /**
     * 재생용 MP4를 만든다(이미 있으면 그대로). 바꿀 필요가 없으면 null.
     * 소리·영상은 되면 그대로 복사하고, 안 되면 H.264/AAC로 다시 압축한다.
     */
    suspend fun ensure(context: Context, job: Job, onProgress: (Float) -> Unit): File? =
        // 자막 입히기와 변환 대기열이 같은 작업을 동시에 바꾸지 않게 한다(뒤에 온 쪽은 앞이 만든 것을 쓴다).
        locks.getOrPut(job.id) { Mutex() }.withLock { make(context, job, onProgress) }

    private val locks = ConcurrentHashMap<Long, Mutex>()

    private suspend fun make(context: Context, job: Job, onProgress: (Float) -> Unit): File? {
        existing(job.id)?.let { return it }
        val src = sourceOf(job) ?: return null
        val info = FfmpegAudio.probe(src) ?: return null
        if (!Playability.needsConversion(info)) return null
        val target = file(context, job.id)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${job.id}.tmp.mp4")
        try {
            FfmpegRunner(context).convertVideo(src, tmp, info, VideoOptions(VideoContainer.MP4, fast = true), onProgress = onProgress)
            if (!tmp.renameTo(target)) throw IOException("재생용 동영상을 저장하지 못했어요.")
        } finally {
            tmp.delete()
        }
        return target
    }
}
