package com.subtitlemaker.desktop.burn

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.pipeline.BrokenVideoException
import com.subtitlemaker.desktop.ffmpeg.FfmpegTools
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 자막 입힌 동영상을 만든다. 동봉한 ffmpeg에는 자막 그리기 기능(libass)이 없어서, 자막을 투명 그림으로 그린 뒤
 * concat 목록(그림마다 보일 시간)으로 영상 위에 얹는다. 영상은 H.264(libx264), 소리는 AAC로 MP4에 담는다.
 */
class BurnIn(private val tools: FfmpegTools, private val workRoot: File) {

    suspend fun make(video: File, segments: List<Segment>, mode: SubtitleMode, out: File, onProgress: (Float) -> Unit): File {
        val (info, err) = tools.probe(video)
        if (info == null) throw BrokenVideoException(listOf("이 파일을 동영상으로 열 수 없어요.", err.trim()).filter { it.isNotEmpty() }.joinToString("\n"))
        val width = info.width ?: throw IOException("이 파일에는 영상 트랙이 없어요.")
        val height = info.height ?: throw IOException("이 파일에는 영상 트랙이 없어요.")
        // x264는 가로·세로가 짝수여야 한다: 영상을 짝수로 맞추고 자막 띠도 그 폭으로 그린다.
        val evenW = width / 2 * 2
        val evenH = height / 2 * 2

        val work = File(workRoot, "burn-" + UUID.randomUUID().toString().take(8))
        out.parentFile?.mkdirs()
        val part = File(out.parentFile, out.name.removeSuffix(".mp4") + ".part.mp4")
        var done = false
        try {
            val list = withContext(Dispatchers.IO) { writePictures(work, OverlayPlan.of(segments, mode), SubtitlePainter(evenW, evenH)) }
            val result = tools.run(
                listOf("-i", video.path, "-f", "concat", "-safe", "0", "-i", list.path) +
                    listOf(
                        "-filter_complex",
                        "[0:v:0]scale=$evenW:$evenH,setsar=1[base];[1:v]format=rgba[sub];" +
                            "[base][sub]overlay=x=0:y=H-h:eof_action=pass:format=auto,format=yuv420p[v]",
                        "-map", "[v]", "-map", "0:a:0?",
                    ) + encoderArgs() + listOf("-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", "-f", "mp4", part.path),
            ) { ms -> info.durationMs?.let { d -> onProgress((ms.toFloat() / d).coerceIn(0f, 0.99f)) } }
            if (result.exitCode != 0 || !part.isFile || part.length() == 0L) {
                throw IOException(listOf("자막 입힌 동영상을 만들지 못했어요.", result.errorTail.trim()).filter { it.isNotEmpty() }.joinToString("\n"))
            }
            withContext(Dispatchers.IO) { Files.move(part.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            done = true
            onProgress(1f)
            return out
        } finally {
            if (!done) part.delete()
            work.deleteRecursively()
            if (workRoot.isDirectory && workRoot.list().isNullOrEmpty()) workRoot.delete()
        }
    }

    /** 그림 파일들과 concat 목록을 [work]에 쓴다. 같은 글은 그림 하나를 같이 쓴다. */
    private fun writePictures(work: File, plan: List<OverlayEntry>, painter: SubtitlePainter): File {
        work.mkdirs()
        ImageIO.write(painter.paint(null), "png", File(work, OverlayPlan.BLANK))
        val names = HashMap<String, String>()
        val items = plan.map { e ->
            val name = e.text?.let { t ->
                names.getOrPut(t) {
                    "c%05d.png".format(names.size + 1).also { ImageIO.write(painter.paint(t), "png", File(work, it)) }
                }
            } ?: OverlayPlan.BLANK
            name to (e.endMs - e.startMs)
        }.ifEmpty { listOf(OverlayPlan.BLANK to 1000L) }
        return File(work, "list.ffconcat").apply { writeText(OverlayPlan.concatScript(items)) }
    }

    /** libx264가 있으면 그것을(화질 좋음), 없으면 Windows 내장 H.264, 그것도 없으면 MPEG-4. */
    private suspend fun encoderArgs(): List<String> = when {
        tools.hasEncoder("libx264") -> listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20")
        tools.hasEncoder("h264_mf") -> listOf("-c:v", "h264_mf", "-b:v", "8M")
        else -> listOf("-c:v", "mpeg4", "-q:v", "3")
    }
}
