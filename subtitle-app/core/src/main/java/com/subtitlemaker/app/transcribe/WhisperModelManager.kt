package com.subtitlemaker.app.transcribe

import com.subtitlemaker.app.net.ApiError
import com.subtitlemaker.app.net.Http
import com.subtitlemaker.app.net.httpError
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

enum class WhisperModel(val fileName: String, val approxBytes: Long) {
    BASE("ggml-base.bin", 148_000_000),
    SMALL("ggml-small.bin", 488_000_000),
}

/** 폰 내 받아쓰기 모델(ggml)을 내려받고 지운다. 받는 중에는 `.part`에 쓰고, 다 받으면 이름을 바꾼다. */
class WhisperModelManager(
    private val dir: File,
    private val http: OkHttpClient = Http.client,
    private val baseUrl: HttpUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/".toHttpUrl(),
    private val minBytesOverride: Long? = null,
) {
    fun file(m: WhisperModel): File = File(dir, m.fileName)

    fun isDownloaded(m: WhisperModel): Boolean = file(m).let { it.isFile && it.length() >= minBytes(m) }

    suspend fun download(m: WhisperModel, onProgress: (Float) -> Unit) {
        dir.mkdirs()
        val part = File(dir, m.fileName + ".part")
        try {
            runInterruptible(Dispatchers.IO) { fetch(m, part, onProgress) }
            if (part.length() < minBytes(m)) throw ApiError.BadResponse("모델 파일을 끝까지 받지 못했어요.")
            val target = file(m)
            target.delete()
            if (!part.renameTo(target)) throw IOException("모델 파일을 저장하지 못했어요.")
            onProgress(1f)
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    fun delete(m: WhisperModel) {
        file(m).delete()
        File(dir, m.fileName + ".part").delete()
    }

    private fun fetch(m: WhisperModel, part: File, onProgress: (Float) -> Unit) {
        val request = Request.Builder().url(baseUrl.resolve(m.fileName)!!).build()
        val response = try {
            http.newCall(request).execute()
        } catch (e: IOException) {
            throw ApiError.Network(e)
        }
        response.use { resp ->
            if (!resp.isSuccessful) throw httpError(resp.code, resp.header("Retry-After"), "")
            val total = resp.body.contentLength().takeIf { it > 0 } ?: m.approxBytes
            val free = dir.usableSpace
            if (free in 1 until total + SPACE_MARGIN) {
                throw IOException("저장 공간이 부족해요. 모델에 약 ${(total + SPACE_MARGIN) / 1_000_000}MB가 필요해요.")
            }
            part.outputStream().use { out ->
                val input = resp.body.byteStream()
                val buf = ByteArray(64 * 1024)
                var done = 0L
                var reported = 0f
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedIOException("cancelled")
                    val n = try {
                        input.read(buf)
                    } catch (e: IOException) {
                        throw ApiError.Network(e)
                    }
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    val f = (done.toFloat() / total).coerceAtMost(0.99f)
                    if (f - reported >= 0.01f) {
                        reported = f
                        onProgress(f)
                    }
                }
            }
        }
    }

    private fun minBytes(m: WhisperModel): Long = minBytesOverride ?: (m.approxBytes * 9 / 10)

    private companion object {
        const val SPACE_MARGIN = 50_000_000L
    }
}
