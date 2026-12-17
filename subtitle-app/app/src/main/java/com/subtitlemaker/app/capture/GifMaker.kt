package com.subtitlemaker.app.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.net.Uri
import com.subtitlemaker.app.gif.GifEncoder
import com.subtitlemaker.app.gif.GifPlan
import com.subtitlemaker.app.model.SubtitleStyle
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/** GIF로 만들 구간과 모양. [width]: 가로 크기(px), [fps]: 1초에 몇 장, [dither]: 색을 점으로 섞어 부드럽게. */
data class GifOptions(
    val startMs: Long,
    val endMs: Long,
    val width: Int = 480,
    val fps: Int = 10,
    val dither: Boolean = true,
    val subtitles: Boolean = true,
)

/** 만든 GIF. [frames]: 장 수, [bytes]: 파일 크기. */
data class GifResult(val uri: Uri, val width: Int, val height: Int, val frames: Int, val bytes: Long)

/** 동영상의 한 구간을 움직이는 GIF로 만들어 갤러리의 Pictures/SubtitleApp에 저장한다. */
class GifMaker(private val context: Context) {

    /**
     * [subtitle]: 원본 시각(ms)에 보여 줄 자막(없으면 null). [typeface]: 자막 글꼴.
     * 장면을 하나씩 읽어 바로 써 넣으므로 길어도 메모리를 많이 쓰지 않는다. 그만두면(취소) 쓰다 만 파일은 지운다.
     */
    suspend fun make(
        video: Uri,
        options: GifOptions,
        name: String,
        style: SubtitleStyle,
        typeface: Typeface?,
        subtitle: (Long) -> String?,
        onProgress: (Float) -> Unit,
    ): GifResult = withContext(Dispatchers.IO) {
        val job = coroutineContext.job
        val reader = FrameReader.open(context, video) ?: throw IOException(UNREADABLE)
        reader.use {
            val times = GifPlan.frameTimesMs(options.startMs, options.endMs, options.fps)
            val delays = GifPlan.delaysCs(times.size, options.fps)
            val (width, height) = GifPlan.size(reader.width, reader.height, options.width)
            val pixels = IntArray(width * height)
            var frames = 0
            var bytes = 0L
            val uri = GalleryImages(context).save(name, "image/gif") { out ->
                val counted = CountingStream(out)
                val encoder = GifEncoder(counted, width, height, dither = options.dither)
                // 못 읽은 장면이 있으면 그 시간은 다음 장면(또는 앞 장면을 한 번 더)에 얹어 전체 길이를 지킨다.
                var waiting = 0
                times.forEachIndexed { i, timeMs ->
                    job.ensureActive()
                    waiting += delays[i]
                    val frame = reader.scaled(timeMs, width, height)?.let { exact(it, width, height, mutable = options.subtitles) }
                    if (frame != null) {
                        if (options.subtitles) subtitle(timeMs)?.let { SubtitlePainter.draw(frame, it, style, typeface) }
                        frame.getPixels(pixels, 0, width, 0, 0, width, height)
                        frame.recycle()
                    }
                    if (frame != null || frames > 0) {
                        encoder.addFrame(pixels, waiting)
                        waiting = 0
                        frames++
                    }
                    onProgress((i + 1f) / times.size)
                }
                if (frames == 0) throw IOException(UNREADABLE)
                encoder.finish()
                bytes = counted.count
            }
            GifResult(uri, width, height, frames, bytes)
        }
    }

    /** 정확히 [width]×[height]인(자막을 그릴 거면 고칠 수 있는) 그림으로 맞춘다. 원래 그림은 버린다. */
    private fun exact(source: Bitmap, width: Int, height: Int, mutable: Boolean): Bitmap {
        var bitmap = source
        if (bitmap.width != width || bitmap.height != height) {
            val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }
        if (mutable && (!bitmap.isMutable || bitmap.config != Bitmap.Config.ARGB_8888)) {
            val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
            bitmap.recycle()
            bitmap = copy
        }
        return bitmap
    }

    /** 쓴 바이트 수를 센다(파일 크기를 알려 주려고). */
    private class CountingStream(private val out: OutputStream) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            count += len
        }

        override fun flush() = out.flush()
    }

    companion object {
        const val UNREADABLE = "이 동영상에서는 장면을 읽을 수 없어요."
    }
}
