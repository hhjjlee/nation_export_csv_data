package com.subtitlemaker.app.ui.thumb

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.export.JobOutput
import com.subtitlemaker.app.ui.ThumbnailPlan
import java.io.File
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** 작업 목록 썸네일과 미리보기 장면. 대표 장면은 filesDir/thumbs에 저장해 다음에 바로 보인다. */
class Thumbnails(context: Context) {
    data class Cover(val image: ImageBitmap, val videoMs: Long)

    private val app = context.applicationContext
    private val dir = File(app.filesDir, "thumbs")
    private val memory = LruCache<Long, Cover>(40)
    // 장면을 못 찾은 작업(작업 번호·자막 입힌 영상·사본이 그대로인 동안은 다시 찾지 않는다).
    private val missing = Collections.synchronizedSet(HashSet<String>())
    // 동영상 해독기는 무거워서 한꺼번에 두 개까지만 연다.
    private val gate = Semaphore(2)

    suspend fun cover(job: Job, output: JobOutput?): Cover? {
        memory.get(job.id)?.let { return it }
        val tag = "${job.id}|${output?.burnedUri}|${job.videoPath}"
        if (tag in missing) return null
        return withContext(Dispatchers.IO) {
            readDisk(job.id) ?: makeCover(job, output)?.also { writeDisk(job.id, it) }
        }?.also { memory.put(job.id, it) } ?: run { missing += tag; null }
    }

    /** 다음 [cover]에서 다시 찾아보게 한다(자막 입힌 영상이 새로 생겼을 때 등). */
    fun retryMissing() = missing.clear()

    /** 장면 띠. 칸 수는 [ThumbnailPlan.stripTimesMs]와 같고, 못 읽은 칸은 null(자리를 지켜 시각과 어긋나지 않게). */
    suspend fun strip(uri: String, durationMs: Long, count: Int = 8): List<ImageBitmap?> {
        val times = ThumbnailPlan.stripTimesMs(durationMs, count)
        if (times.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            gate.withPermit {
                withRetriever(uri) { r -> times.map { t -> grab(r, t, 240)?.asImageBitmap() } } ?: times.map { null }
            }
        }
    }

    suspend fun frameAt(uri: String, timeMs: Long, widthPx: Int = 320): ImageBitmap? = withContext(Dispatchers.IO) {
        gate.withPermit { withRetriever(uri) { r -> grab(r, timeMs, widthPx)?.asImageBitmap() } }
    }

    fun forget(jobId: Long) {
        memory.remove(jobId)
        missing.removeAll { it.startsWith("$jobId|") }
        File(dir, "$jobId.jpg").delete()
        File(dir, "$jobId.ms").delete()
    }

    private suspend fun makeCover(job: Job, output: JobOutput?): Cover? {
        val copyExists = job.videoPath?.let { File(it).isFile } == true
        val sources = ThumbnailPlan.sources(job.videoPath, copyExists, job.sourceUri, originalDeleted(output), output?.burnedUri)
        val at = ThumbnailPlan.coverTimeMs(job.durationMs)
        for (s in sources) {
            val bmp = gate.withPermit { withRetriever(s) { r -> grab(r, at, 320) } } ?: continue
            return Cover(bmp.asImageBitmap(), at)
        }
        return null
    }

    private fun originalDeleted(output: JobOutput?): Boolean = output?.originalDeletedAt != null

    private fun readDisk(id: Long): Cover? = try {
        val jpg = File(dir, "$id.jpg")
        if (!jpg.isFile) null
        else BitmapFactory.decodeFile(jpg.path)?.let { Cover(it.asImageBitmap(), File(dir, "$id.ms").takeIf { f -> f.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0L) }
    } catch (_: Exception) {
        null
    }

    private fun writeDisk(id: Long, cover: Cover) {
        try {
            dir.mkdirs()
            val tmp = File(dir, "$id.jpg.tmp")
            tmp.outputStream().use { cover.image.asAndroidBitmap().compress(Bitmap.CompressFormat.JPEG, 82, it) }
            tmp.renameTo(File(dir, "$id.jpg"))
            File(dir, "$id.ms").writeText(cover.videoMs.toString())
        } catch (_: Exception) {
            // 저장 못 해도 이번에는 메모리에서 보인다.
        }
    }

    private inline fun <T> withRetriever(source: String, block: (MediaMetadataRetriever) -> T?): T? {
        val r = MediaMetadataRetriever()
        return try {
            if (source.startsWith("/")) r.setDataSource(source) else r.setDataSource(app, Uri.parse(source))
            block(r)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    private fun grab(r: MediaMetadataRetriever, timeMs: Long, widthPx: Int): Bitmap? = try {
        val us = timeMs * 1000
        val opt = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        if (Build.VERSION.SDK_INT >= 27) {
            r.getScaledFrameAtTime(us, opt, widthPx, widthPx)
        } else {
            r.getFrameAtTime(us, opt)?.let { full ->
                if (full.width <= widthPx) full
                else Bitmap.createScaledBitmap(full, widthPx, (full.height * widthPx.toFloat() / full.width).toInt().coerceAtLeast(1), true)
                    .also { if (it !== full) full.recycle() }
            }
        }
    } catch (_: Exception) {
        null
    }
}

