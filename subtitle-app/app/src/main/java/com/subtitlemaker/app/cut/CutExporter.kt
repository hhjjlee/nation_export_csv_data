package com.subtitlemaker.app.cut

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.Effect
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.subtitlemaker.app.app
import com.subtitlemaker.app.export.BurnFailure
import com.subtitlemaker.app.export.BurnInExporter
import com.subtitlemaker.app.export.SrtFileName
import com.subtitlemaker.app.export.SubtitleTextOverlay
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.SubtitleStyle
import com.subtitlemaker.app.ui.SubtitleTypefaces
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * 동영상 편집기의 결과를 만든다: 조각들을 이어서 한 편으로([CutSave.JOIN]), 또는 조각마다 따로([CutSave.EACH]).
 * 크기가 다른 동영상은 첫 조각의 크기 안에 맞추고 남는 곳은 검은 띠로 채운다. 소리가 없는 동영상은 그 동안 조용하게 둔다.
 */
@OptIn(UnstableApi::class)
class CutExporter(private val context: Context) {
    /** 저장한 동영상 주소들. 일부만 저장하고 실패하면 [PartialFailure]. */
    class PartialFailure(val saved: List<Uri>, cause: Throwable) : IOException(cause.message, cause)

    suspend fun export(job: CutJob, onProgress: (Float) -> Unit): List<Uri> {
        val settings = context.app.settings.settings.first()
        val rule = settings.fileNames
        val style = settings.subtitleStyle
        val groups: List<List<CutClip>> = if (job.save == CutSave.JOIN) listOf(job.clips) else job.clips.map { listOf(it) }
        val total = groups.sumOf { g -> g.sumOf { it.lengthMs } }.coerceAtLeast(1)
        var doneMs = 0L
        val saved = mutableListOf<Uri>()
        for ((i, group) in groups.withIndex()) {
            val share = group.sumOf { it.lengthMs }
            val base = doneMs
            val part = if (job.save == CutSave.JOIN) null else i + 1
            // 저장 창에서 이름을 정했으면 그 이름(조각마다면 _01, _02 …), 아니면 규칙대로 CUT_….
            val name = job.customName?.let { SrtFileName.custom(it, part) } ?: SrtFileName.cut(job.name, part, rule)
            try {
                // 자막은 그 결과 동영상 위의 시각으로(조각마다 따로면 조각 처음이 0초).
                val subs = if (job.subtitles.isEmpty()) emptyList() else CutSubtitles.segments(group, job.subtitles)
                saved += one(job.sources, group, name, Burn(subs, style), job.look) { p -> onProgress(((base + share * p) / total).toFloat()) }
            } catch (e: Exception) {
                if (saved.isEmpty() || e is kotlinx.coroutines.CancellationException) throw e
                throw PartialFailure(saved.toList(), e)
            }
            doneMs += share
        }
        onProgress(1f)
        return saved
    }

    /** 입힐 자막. [segments]가 비면 자막 없이. */
    private class Burn(val segments: List<Segment>, val style: SubtitleStyle)

    private suspend fun one(sources: List<CutSource>, clips: List<CutClip>, name: String, burn: Burn, look: CutLook, onProgress: (Float) -> Unit): Uri {
        val out = File(context.cacheDir, "cut-${System.nanoTime()}.mp4")
        try {
            try {
                withContext(Dispatchers.Main) { transform(sources, clips, burn, look, out, safe = false, onProgress) }
            } catch (e: Failure) {
                if (!BurnFailure.retrySafe(e.codeName)) throw IOException(BurnFailure.explain(e.codeName, e.detail, edit = true), e)
                out.delete()
                onProgress(0f)
                try {
                    withContext(Dispatchers.Main) { transform(sources, clips, burn, look, out, safe = true, onProgress) }
                } catch (again: Failure) {
                    throw IOException(BurnFailure.explain(again.codeName, again.detail, retried = true, edit = true), again)
                }
            }
            return withContext(Dispatchers.IO) { BurnInExporter(context).publish(out, name) }
        } finally {
            out.delete()
        }
    }

    private class Failure(val codeName: String, val detail: String?, cause: ExportException) : IOException(detail, cause)

    private suspend fun transform(sources: List<CutSource>, clips: List<CutClip>, burn: Burn, look: CutLook, out: File, safe: Boolean, onProgress: (Float) -> Unit) =
        suspendCancellableCoroutine { cont ->
            // 키우기는 결과 크기로(다시 만드는 안전 모드에서는 키우지 않는다). 색·선명도는 크기를 맞춘 뒤, 자막을 그리기 전에.
            val (w, h) = CutOutput.size(sources, clips, safe, look)
            val lookEffects = LookEffects.of(look)
            val typeface = if (burn.segments.isEmpty()) null else SubtitleTypefaces.of(context, burn.style)
            val items = clips.map { c ->
                val media = MediaItem.Builder()
                    .setUri(Uri.parse(sources[c.source].uri))
                    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.startMs).setEndPositionMs(c.endMs).build())
                    .build()
                // 이어 붙인 동영상의 장면은 결과 동영상 위의 시각으로 들어오므로(앞 조각 길이만큼 밀려서),
                // 자막도 결과 시각 그대로 찾는다. 크기를 맞춘 뒤 그 위에 그려 글자 크기가 조각마다 같다.
                val effects = listOf<Effect>(Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT)) + lookEffects + listOfNotNull<Effect>(
                    if (burn.segments.isEmpty()) null
                    else OverlayEffect(listOf(SubtitleTextOverlay(burn.segments, SubtitleMode.SOURCE, burn.style, typeface))),
                )
                EditedMediaItem.Builder(media).setEffects(Effects(emptyList(), effects)).build()
            }
            val sequence = EditedMediaItemSequence.Builder(items).experimentalSetForceAudioTrack(true).build()
            val composition = Composition.Builder(sequence).build()
            val handler = Handler(Looper.getMainLooper())
            val holder = ProgressHolder()
            var poll: Runnable? = null
            val builder = Transformer.Builder(context)
            if (safe) {
                builder.setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setEncoderFactory(DefaultEncoderFactory.Builder(context).setEnableFallback(true).build())
            }
            val transformer = builder.addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    poll?.let(handler::removeCallbacks)
                    onProgress(1f)
                    if (cont.isActive) cont.resume(Unit)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    poll?.let(handler::removeCallbacks)
                    val detail = generateSequence<Throwable>(exportException) { it.cause }.mapNotNull { it.message }.lastOrNull()
                    if (cont.isActive) cont.resumeWithException(Failure(exportException.errorCodeName, detail, exportException))
                }
            }).build()
            val tick = object : Runnable {
                override fun run() {
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                    handler.postDelayed(this, 500)
                }
            }
            poll = tick
            transformer.start(composition, out.absolutePath)
            handler.postDelayed(tick, 500)
            cont.invokeOnCancellation {
                handler.post {
                    handler.removeCallbacks(tick)
                    transformer.cancel()
                }
            }
        }
}
