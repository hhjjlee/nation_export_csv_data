package com.subtitlemaker.desktop.ffmpeg

import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** ffmpeg 실행 결과: 종료 코드와 오류 출력의 마지막 몇 줄. */
class FfmpegResult(val exitCode: Int, val errorTail: String)

/** ffprobe로 본 파일 정보. 길이를 모르면 [durationMs]가 null. */
class MediaInfo(val durationMs: Long?, val audioStreams: Int, val width: Int?, val height: Int?)

/** 찾아 둔 ffmpeg·ffprobe 실행 파일. */
class FfmpegTools(val ffmpeg: File, val ffprobe: File) {
    /**
     * ffmpeg를 실행한다. 진행 상황(처리한 재생 시각, 밀리초)을 [onTimeMs]로 알린다.
     * 코루틴이 취소되면 ffmpeg를 바로 끝낸다.
     */
    suspend fun run(args: List<String>, onTimeMs: (Long) -> Unit = {}): FfmpegResult {
        val cmd = listOf(ffmpeg.path, "-hide_banner", "-nostdin", "-y", "-nostats", "-progress", "pipe:1", "-stats_period", "0.5") + args
        return exec(cmd) { line -> FfmpegProgress.outTimeMs(line)?.let(onTimeMs) }.let { FfmpegResult(it.first, it.third) }
    }

    private var encoders: Set<String>? = null

    /** 이 ffmpeg에 [name] 인코더가 들어 있는지. */
    suspend fun hasEncoder(name: String): Boolean {
        val known = encoders ?: exec(listOf(ffmpeg.path, "-hide_banner", "-encoders")) {}.second.lines()
            .mapNotNull { line -> line.trim().split(Regex("\\s+")).getOrNull(1) }.toSet().also { encoders = it }
        return name in known
    }

    /**
     * 동영상 길이·소리 트랙 수·화면 크기. 파일을 동영상으로 열 수 없으면 null과 오류 출력.
     * 휴대폰으로 세워 찍은 영상(회전 정보 90°/270°)은 ffmpeg가 돌려서 풀므로, 그 방향의 가로·세로를 돌려준다.
     */
    suspend fun probe(file: File): Pair<MediaInfo?, String> {
        val (code, out, err) = exec(
            listOf(ffprobe.path, "-v", "error", "-show_entries", "format=duration:stream=codec_type,width,height:stream_side_data=rotation:stream_tags=rotate", "-of", "json", file.path),
        ) {}
        if (code != 0) return null to err
        return try {
            val root = Json.parseToJsonElement(out).jsonObject
            val streams = root["streams"]?.jsonArray.orEmpty().map { it.jsonObject }
            val video = streams.firstOrNull { it["codec_type"]?.jsonPrimitive?.contentOrNull == "video" }
            val duration = root["format"]?.jsonObject?.get("duration")?.jsonPrimitive?.doubleOrNull
            if (streams.isEmpty()) return null to err
            val w = video?.get("width")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            val h = video?.get("height")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            val rotation = video?.let { v ->
                v["side_data_list"]?.jsonArray?.firstNotNullOfOrNull { it.jsonObject["rotation"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() }
                    ?: v["tags"]?.jsonObject?.get("rotate")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
            } ?: 0.0
            val sideways = Math.floorMod(Math.round(rotation).toInt(), 180) == 90
            MediaInfo(
                durationMs = duration?.takeIf { it > 0 }?.let { (it * 1000).toLong() },
                audioStreams = streams.count { it["codec_type"]?.jsonPrimitive?.contentOrNull == "audio" },
                width = if (sideways) h else w,
                height = if (sideways) w else h,
            ) to err
        } catch (_: Exception) {
            null to err
        }
    }

    /**
     * 프로세스를 돌려 (종료 코드, 표준 출력 전부 — [onLine]에도 한 줄씩, 오류 출력 끝부분)을 돌려준다.
     * 취소되면 프로세스를 죽이고, 그러면 출력이 닫혀 읽기도 끝난다.
     */
    private suspend fun exec(cmd: List<String>, onLine: (String) -> Unit): Triple<Int, String, String> = coroutineScope {
        val p = ChildProcesses.start(ProcessBuilder(cmd))
        val tail = StderrTail(40)
        val err = thread(isDaemon = true, name = "ffmpeg-stderr") {
            try {
                p.errorStream.bufferedReader(Charsets.UTF_8).forEachLine(tail::add)
            } catch (_: Exception) {
            }
        }
        val out = StringBuilder()
        val reader = async(Dispatchers.IO) {
            try {
                p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                    out.appendLine(line)
                    onLine(line)
                }
            } catch (_: Exception) {
            }
            p.waitFor()
        }
        try {
            val code = reader.await()
            err.join(2000)
            Triple(code, out.toString(), tail.text())
        } finally {
            if (p.isAlive) p.destroyForcibly()
        }
    }
}

object Ffmpeg {
    val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows")
    private val exe = if (isWindows) ".exe" else ""

    /** 프로그램 폴더(실행기가 subtitle.home으로 알려 준다). 없으면 지금 폴더. */
    fun appHome(): File = File(System.getProperty("subtitle.home") ?: System.getProperty("user.dir"))

    /** 프로그램 폴더 안 `ffmpeg` 폴더를 먼저, 없으면 PATH에서 찾는다. 둘 다 없으면 null. */
    fun locate(appHome: File = appHome(), path: String = System.getenv("PATH").orEmpty()): FfmpegTools? {
        val dirs = listOf(File(appHome, "ffmpeg")) + path.split(File.pathSeparatorChar).filter { it.isNotBlank() }.map(::File)
        return dirs.firstNotNullOfOrNull { d ->
            val f = File(d, "ffmpeg$exe")
            val p = File(d, "ffprobe$exe")
            if (f.isFile && p.isFile) FfmpegTools(f.absoluteFile, p.absoluteFile) else null
        }
    }

    /** ffmpeg를 찾지 못했을 때 보여 줄 말. */
    fun missingText(appHome: File = appHome()): String =
        "동영상 처리 프로그램(ffmpeg)을 찾지 못했어요. 압축을 풀었던 폴더 그대로 실행했는지 확인해 주세요. " +
            "(찾은 곳: ${File(appHome, "ffmpeg").path})"
}

object FfmpegProgress {
    /** `-progress` 출력 한 줄에서 처리한 재생 시각(밀리초). 그런 줄이 아니면 null. */
    fun outTimeMs(line: String): Long? {
        if (!line.startsWith("out_time_us=")) return null
        return line.substringAfter('=').trim().toLongOrNull()?.takeIf { it >= 0 }?.div(1000)
    }
}

/** 오류 출력은 길 수 있어 마지막 [max]줄만 남긴다. */
class StderrTail(private val max: Int) {
    private val lines = ArrayDeque<String>()

    @Synchronized
    fun add(line: String) {
        lines.addLast(line)
        while (lines.size > max) lines.removeFirst()
    }

    @Synchronized
    fun text(): String = lines.joinToString("\n")
}
