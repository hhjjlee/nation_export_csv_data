package com.subtitlemaker.app.audio

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * 안드로이드 기본 분석기가 소리를 못 찾는 동영상용 대안. Media3(ExoPlayer와 같은 분석기)로 소리만 다시 디코드하면서
 * [PcmTeeAudioProcessor]로 PCM을 받아 적는다. 이때 만들어지는 오디오 파일은 버린다.
 */
@OptIn(UnstableApi::class)
class Media3AudioDecoder(private val context: Context) {

    suspend fun decode(video: File, write: (ShortArray) -> Unit, onProgress: (Float) -> Unit) {
        val scratch = File(context.cacheDir, "audio-${System.nanoTime()}.mp4")
        val tee = PcmTeeAudioProcessor(write)
        try {
            withContext(Dispatchers.Main) { transform(video, scratch, tee, onProgress) }
            tee.finish()
        } finally {
            scratch.delete()
        }
    }

    private suspend fun transform(video: File, out: File, tee: PcmTeeAudioProcessor, onProgress: (Float) -> Unit) =
        suspendCancellableCoroutine { cont ->
            val handler = Handler(Looper.getMainLooper())
            val holder = ProgressHolder()
            var poll: Runnable? = null
            val transformer = Transformer.Builder(context)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        poll?.let(handler::removeCallbacks)
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        poll?.let(handler::removeCallbacks)
                        if (cont.isActive) cont.resumeWithException(IOException(exportException.message ?: "Media3 디코드 실패", exportException))
                    }
                })
                .build()
            val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(video)))
                .setRemoveVideo(true)
                .setEffects(Effects(listOf(tee), emptyList()))
                .build()
            val tick = object : Runnable {
                override fun run() {
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                    handler.postDelayed(this, 500)
                }
            }
            poll = tick
            transformer.start(item, out.absolutePath)
            handler.postDelayed(tick, 500)
            cont.invokeOnCancellation {
                handler.post {
                    handler.removeCallbacks(tick)
                    transformer.cancel()
                }
            }
        }
}
