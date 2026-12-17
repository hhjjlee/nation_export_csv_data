package com.subtitlemaker.app.ui.editor

import android.graphics.Bitmap
import android.net.Uri
import com.subtitlemaker.app.App
import com.subtitlemaker.app.capture.FrameCheck
import com.subtitlemaker.app.capture.FrameReader
import com.subtitlemaker.app.capture.GalleryImages
import com.subtitlemaker.app.capture.GifMaker
import com.subtitlemaker.app.capture.GifOptions
import com.subtitlemaker.app.capture.SubtitlePainter
import com.subtitlemaker.app.export.SrtFileName
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleLookup
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.displayText
import com.subtitlemaker.app.ui.SubtitleTypefaces
import com.subtitlemaker.app.ui.ToolText
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 편집 화면의 장면 캡처와 GIF 만들기. 편집 화면을 닫으면([scope]가 끝나면) 하던 일을 멈춘다.
 * [segments]: 지금 자막. [say]: 화면 아래에 띄울 말.
 */
class EditorTools(
    private val app: App,
    private val scope: CoroutineScope,
    private val segments: () -> List<Segment>,
    private val say: (String) -> Unit,
) {
    /** 플레이어 위에 잠깐 띄울 말(캡처 저장 중, 저장했어요). 없으면 null. */
    val notice = MutableStateFlow<String?>(null)

    /** GIF 만들기 진행률(0~1). 만들고 있지 않으면 null. */
    val gifProgress = MutableStateFlow<Float?>(null)

    private var captureJob: Job? = null
    private var noticeJob: Job? = null
    private var gifJob: Job? = null

    /**
     * [positionMs]의 장면을 영상 원래 크기 그대로 PNG로 저장한다. [screen]: 지금 화면에 보이는 장면을 복사해 오는 방법.
     * [remember]: 자막을 넣을지 고른 것을 다음에도 쓰게 남긴다(고를 수 없었던 때는 남기지 않는다).
     */
    fun capture(
        video: Uri,
        videoName: String,
        positionMs: Long,
        withSubtitle: Boolean,
        mode: SubtitleMode,
        remember: Boolean,
        screen: suspend () -> Bitmap?,
    ) {
        if (captureJob?.isActive == true) return
        captureJob = scope.launch {
            show("캡처 저장 중…", null)
            val result = try {
                if (remember) app.settings.update { it.copy(toolSubtitles = withSubtitle) }
                val frame = grab(video, positionMs, screen)
                if (frame == null) "장면을 읽지 못해 캡처하지 못했어요." else save(frame, videoName, positionMs, withSubtitle, mode)
            } catch (e: CancellationException) {
                throw e
            } catch (_: OutOfMemoryError) {
                "메모리가 모자라 캡처하지 못했어요."
            } catch (e: Exception) {
                "캡처를 저장하지 못했어요: ${e.message}"
            }
            show(result, NOTICE_MS)
        }
    }

    /**
     * 화면에 보이는 바로 그 장면을 영상 원래 크기로 복사한다. 복사하지 못했거나 빈 화면이면 동영상 파일에서 직접 읽는다.
     */
    private suspend fun grab(video: Uri, positionMs: Long, screen: suspend () -> Bitmap?): Bitmap? {
        val copied = try {
            screen()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (copied != null && !blank(copied)) return copied
        val read = withContext(Dispatchers.IO) { FrameReader.open(app, video)?.use { it.full(positionMs) } }
        if (read != null) {
            copied?.recycle()
            return read
        }
        // 파일에서도 못 읽었으면 복사한 것을 쓴다(정말 검은 장면일 수 있다).
        return copied
    }

    private fun blank(bitmap: Bitmap): Boolean =
        FrameCheck.isBlank(FrameCheck.samplePoints(bitmap.width, bitmap.height).map { (x, y) -> bitmap.getPixel(x, y) }.toIntArray())

    /** 자막을 그리고(고른 경우) 갤러리에 PNG로 저장한다. 돌려주는 값: 플레이어 위에 띄울 결과. */
    private suspend fun save(frame: Bitmap, videoName: String, positionMs: Long, withSubtitle: Boolean, mode: SubtitleMode): String {
        val settings = app.settings.settings.first()
        val style = settings.subtitleStyle
        val line = if (withSubtitle) SubtitleLookup.at(segments().sortedBy { it.startMs }, positionMs)?.displayText(mode)?.trim().orEmpty() else ""
        return withContext(Dispatchers.Default) {
            var bitmap = frame
            try {
                if (line.isNotEmpty()) {
                    if (!bitmap.isMutable || bitmap.config != Bitmap.Config.ARGB_8888) {
                        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true) ?: throw IOException("그림을 고칠 수 없어요.")
                        bitmap.recycle()
                        bitmap = copy
                    }
                    SubtitlePainter.draw(bitmap, line, style, SubtitleTypefaces.of(app, style))
                }
                val picture = bitmap
                GalleryImages(app).save(SrtFileName.capture(videoName, positionMs, settings.fileNames), "image/png") { out ->
                    // PNG는 화질을 잃지 않는다(100은 쓰이지 않는 값).
                    if (!picture.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("그림 파일로 바꾸지 못했어요.")
                }
                ToolText.captureSaved(bitmap.width, bitmap.height, withSubtitle, line.isNotEmpty()) + "\n" + GalleryImages.WHERE
            } finally {
                bitmap.recycle()
            }
        }
    }

    /** [forMs] 동안 보여 주고 지운다. null이면 다음 말이 올 때까지 둔다. */
    private fun show(text: String, forMs: Long?) {
        noticeJob?.cancel()
        notice.value = text
        if (forMs != null) {
            noticeJob = scope.launch {
                delay(forMs)
                notice.value = null
            }
        }
    }

    /** [options]대로 GIF를 만든다. 이미 만들고 있으면 아무것도 하지 않는다. [remember]: 자막 넣기 선택을 남긴다. */
    fun makeGif(video: Uri, videoName: String, options: GifOptions, mode: SubtitleMode, remember: Boolean) {
        if (gifJob?.isActive == true) return
        gifJob = scope.launch {
            gifProgress.value = 0f
            try {
                if (remember) app.settings.update { it.copy(toolSubtitles = options.subtitles) }
                val settings = app.settings.settings.first()
                val style = settings.subtitleStyle
                val sorted = segments().sortedBy { it.startMs }
                val result = GifMaker(app).make(
                    video = video,
                    options = options,
                    name = SrtFileName.gif(videoName, options.startMs, settings.fileNames),
                    style = style,
                    typeface = if (options.subtitles) SubtitleTypefaces.of(app, style) else null,
                    subtitle = { ms -> SubtitleLookup.at(sorted, ms)?.displayText(mode)?.trim()?.takeIf { it.isNotEmpty() } },
                    onProgress = { gifProgress.value = it },
                )
                say(ToolText.gifSaved(result.width, result.height, result.frames, result.bytes) + " · " + GalleryImages.WHERE)
            } catch (e: CancellationException) {
                throw e
            } catch (_: OutOfMemoryError) {
                say("메모리가 모자라 GIF를 만들지 못했어요. 크기를 줄여 보세요.")
            } catch (e: Exception) {
                say("GIF를 만들지 못했어요: ${e.message}")
            } finally {
                gifProgress.value = null
            }
        }
    }

    fun cancelGif() {
        val job = gifJob ?: return
        if (!job.isActive) return
        job.cancel()
        say("GIF 만들기를 그만뒀어요.")
    }

    private companion object {
        /** 캡처 결과를 플레이어 위에 보여 주는 시간. */
        const val NOTICE_MS = 3_500L
    }
}
