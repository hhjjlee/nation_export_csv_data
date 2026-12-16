@file:OptIn(UnstableApi::class)

package com.subtitlemaker.app.export

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.SubtitleStyle
import com.subtitlemaker.app.ui.SubtitleTypefaces
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** 자막을 영상에 입혀(하드섭) 갤러리의 Movies/SubtitleApp에 저장한다. */
class BurnInExporter(private val context: Context) {

    suspend fun export(
        video: Uri,
        segments: List<Segment>,
        mode: SubtitleMode,
        displayName: String,
        style: SubtitleStyle,
        onProgress: (Float) -> Unit,
    ): Uri {
        val out = File(context.cacheDir, "burnin-${System.currentTimeMillis()}.mp4")
        try {
            try {
                withContext(Dispatchers.Main) { transform(video, out, segments, mode, style, safe = false, onProgress) }
            } catch (e: TransformFailure) {
                // 코덱·화면 처리 문제면 휴대폰이 거의 다 지원하는 설정(H.264, 짧은 변 720, 인코더 대체 허용)으로 한 번 더 해 본다.
                if (!BurnFailure.retrySafe(e.codeName)) throw IOException(BurnFailure.explain(e.codeName, e.detail), e)
                out.delete()
                onProgress(0f)
                try {
                    withContext(Dispatchers.Main) { transform(video, out, segments, mode, style, safe = true, onProgress) }
                } catch (again: TransformFailure) {
                    throw IOException(BurnFailure.explain(again.codeName, again.detail, retried = true), again)
                }
            }
            return withContext(Dispatchers.IO) { publish(out, SrtFileName.video(displayName)) }
        } finally {
            out.delete()
        }
    }

    /** Transformer의 실패. [codeName]: ExportException의 오류 이름. */
    private class TransformFailure(val codeName: String, val detail: String?, cause: ExportException) : IOException(detail, cause)

    private suspend fun transform(
        video: Uri,
        out: File,
        segments: List<Segment>,
        mode: SubtitleMode,
        style: SubtitleStyle,
        safe: Boolean,
        onProgress: (Float) -> Unit,
    ) =
        suspendCancellableCoroutine { cont ->
            val handler = Handler(Looper.getMainLooper())
            val holder = ProgressHolder()
            var poll: Runnable? = null
            val builder = Transformer.Builder(context)
            if (safe) {
                builder.setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setEncoderFactory(DefaultEncoderFactory.Builder(context).setEnableFallback(true).build())
            }
            val transformer = builder
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        poll?.let(handler::removeCallbacks)
                        onProgress(1f)
                        if (cont.isActive) cont.resume(Unit)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        poll?.let(handler::removeCallbacks)
                        val detail = generateSequence<Throwable>(exportException) { it.cause }.mapNotNull { it.message }.lastOrNull()
                        if (cont.isActive) cont.resumeWithException(TransformFailure(exportException.errorCodeName, detail, exportException))
                    }
                })
                .build()
            val item = EditedMediaItem.Builder(MediaItem.fromUri(video))
                .setEffects(
                    Effects(
                        emptyList(),
                        // 안전한 설정: 먼저 크기를 줄이고(짧은 변 720) 그 위에 자막을 그린다.
                        listOfNotNull(
                            if (safe) Presentation.createForShortSide(720) else null,
                            OverlayEffect(listOf(SubtitleTextOverlay(segments, mode, style, SubtitleTypefaces.of(context, style)))),
                        ),
                    ),
                )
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

    private fun publish(file: File, name: String): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/SubtitleApp")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: throw IOException("갤러리에 저장하지 못했어요.")
            try {
                (resolver.openOutputStream(uri) ?: throw IOException("갤러리에 저장하지 못했어요.")).use { o -> file.inputStream().use { it.copyTo(o) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            return uri
        }
        // Android 9 이하: 권한 없이 쓸 수 있는 앱 전용 Movies 폴더에 둔다.
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "SubtitleApp").apply { mkdirs() }
        val target = File(dir, name)
        file.copyTo(target, overwrite = true)
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf("video/mp4"), null)
        return Uri.fromFile(target)
    }
}
