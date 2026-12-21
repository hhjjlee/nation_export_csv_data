package com.subtitlemaker.app.convert

/** 동영상 형식. [ffFormat]: FFmpeg 먹서 이름. */
@kotlinx.serialization.Serializable
enum class VideoContainer(val ext: String, val mime: String, val ffFormat: String, val label: String) {
    MP4("mp4", "video/mp4", "mp4", "MP4 (어디서나 재생)"),
    MKV("mkv", "video/x-matroska", "matroska", "MKV"),
    MOV("mov", "video/quicktime", "mov", "MOV"),
    AVI("avi", "video/x-msvideo", "avi", "AVI"),
    WEBM("webm", "video/webm", "webm", "WEBM (VP9)"),
}

@kotlinx.serialization.Serializable
enum class AudioFormat(val ext: String, val mime: String, val label: String) {
    MP3("mp3", "audio/mpeg", "MP3"),
    M4A("m4a", "audio/mp4", "M4A (AAC)"),
    WAV("wav", "audio/wav", "WAV (무손실, 큼)"),
    FLAC("flac", "audio/flac", "FLAC (무손실)"),
}

/** [fast]: 다시 압축하지 않아도 되는 트랙은 그대로 복사(빠르고 화질 그대로). [upscaleShortSide]: 선명하게 키울 짧은 변. */
data class VideoOptions(val container: VideoContainer, val fast: Boolean = true, val upscaleShortSide: Int? = null)

/** ffmpeg 프로그램 인자 만들기. 입력·출력은 파일 경로. */
object FfmpegArgs {
    private val COMMON = listOf("-hide_banner", "-nostdin", "-y", "-nostats", "-loglevel", "error", "-progress", "pipe:1")

    private val COPY_VIDEO = mapOf(
        VideoContainer.MP4 to setOf("h264", "hevc", "mpeg4", "av1"),
        VideoContainer.MOV to setOf("h264", "hevc", "mpeg4"),
        VideoContainer.MKV to setOf("h264", "hevc", "mpeg4", "vp8", "vp9", "av1"),
        VideoContainer.AVI to setOf("h264", "mpeg4"),
        VideoContainer.WEBM to setOf("vp8", "vp9", "av1"),
    )
    private val COPY_AUDIO = mapOf(
        VideoContainer.MP4 to setOf("aac", "mp3", "ac3", "eac3", "alac"),
        VideoContainer.MOV to setOf("aac", "mp3", "alac"),
        VideoContainer.MKV to setOf("aac", "mp3", "ac3", "eac3", "flac", "opus", "vorbis"),
        VideoContainer.AVI to setOf("mp3", "ac3"),
        VideoContainer.WEBM to setOf("opus", "vorbis"),
    )

    /** 차례로 시도할 동영상 인코더(하드웨어 먼저). WEBM은 휴대폰에 VP9/VP8 인코더가 있어야 한다. */
    fun videoEncoders(c: VideoContainer): List<String> = when (c) {
        VideoContainer.WEBM -> listOf("vp9_mediacodec", "vp8_mediacodec")
        VideoContainer.AVI -> listOf("h264_mediacodec", "mpeg4")
        else -> listOf("h264_mediacodec", "hevc_mediacodec", "mpeg4")
    }

    /** 하드웨어 인코더에 줄 비트레이트: 화소 × 초당 장 수 × 0.13비트, 1~60Mbps. */
    fun bitrate(width: Int, height: Int, fps: Double): Long {
        val f = if (fps in 1.0..120.0) fps else 30.0
        return (width.toLong() * height * f * 0.13).toLong().coerceIn(1_000_000L, 60_000_000L)
    }

    fun canCopyVideo(info: MediaInfo, o: VideoOptions) =
        o.fast && o.upscaleShortSide == null && info.video?.codec in COPY_VIDEO.getValue(o.container)

    fun canCopyAudio(info: MediaInfo, o: VideoOptions) = o.fast && info.audio?.codec in COPY_AUDIO.getValue(o.container)

    fun video(input: String, output: String, info: MediaInfo, o: VideoOptions, encoder: String): List<String> {
        val a = COMMON.toMutableList()
        a += listOf("-i", input, "-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn")
        val v = info.video
        if (canCopyVideo(info, o)) {
            a += listOf("-c:v", "copy")
        } else {
            val (dw, dh) = v?.displaySize ?: (1280 to 720)
            val up = o.upscaleShortSide?.let { Upscale.size(dw, dh, it) }
            val (w, h) = up ?: (dw / 2 * 2 to dh / 2 * 2)
            val filter = if (up != null) "scale=$w:$h:flags=lanczos,unsharp=5:5:0.6:5:5:0.0,setsar=1"
            else "scale=trunc(iw/2)*2:trunc(ih/2)*2"
            a += listOf("-vf", filter)
            if (encoder.endsWith("_mediacodec")) {
                val rate = bitrate(w, h, v?.fps ?: 30.0).let { if (encoder.startsWith("h264")) it else it * 7 / 10 }
                a += listOf("-c:v", encoder, "-b:v", rate.toString(), "-pix_fmt", "nv12")
            } else {
                a += listOf("-c:v", encoder, "-q:v", "3", "-pix_fmt", "yuv420p")
            }
        }
        if (info.audio != null) {
            a += when {
                canCopyAudio(info, o) -> listOf("-c:a", "copy")
                o.container == VideoContainer.WEBM -> listOf("-c:a", "opus", "-strict", "-2", "-b:a", "128k", "-ar", "48000", "-ac", "2")
                o.container == VideoContainer.AVI -> listOf("-c:a", "libmp3lame", "-b:a", "192k")
                else -> listOf("-c:a", "aac", "-b:a", "192k") + if (info.audio.sampleRate > 48000) listOf("-ar", "48000") else emptyList()
            }
        }
        if (o.container == VideoContainer.MP4 || o.container == VideoContainer.MOV) a += listOf("-movflags", "+faststart")
        a += listOf("-f", o.container.ffFormat, output)
        return a
    }

    fun audio(input: String, output: String, info: MediaInfo, f: AudioFormat, fast: Boolean): List<String> {
        val a = COMMON.toMutableList()
        a += listOf("-i", input, "-vn", "-sn", "-dn", "-map", "0:a:0")
        val codec = info.audio?.codec
        a += when (f) {
            AudioFormat.MP3 -> if (fast && codec == "mp3") listOf("-c:a", "copy") else listOf("-c:a", "libmp3lame", "-q:a", "2")
            AudioFormat.M4A -> if (fast && codec == "aac") listOf("-c:a", "copy") else listOf("-c:a", "aac", "-b:a", "192k")
            AudioFormat.WAV -> listOf("-c:a", "pcm_s16le")
            AudioFormat.FLAC -> listOf("-c:a", "flac")
        }
        a += listOf("-f", if (f == AudioFormat.M4A) "ipod" else f.ext, output)
        return a
    }
}

object FfmpegProgress {
    /** -progress 줄 하나에서 진행률(0~1). 진행 줄이 아니면 null. */
    fun of(line: String, durationUs: Long): Float? {
        if (line.trim() == "progress=end") return 1f
        val v = when {
            line.startsWith("out_time_us=") -> line.removePrefix("out_time_us=")
            // FFmpeg는 out_time_ms에도 마이크로초를 적는다.
            line.startsWith("out_time_ms=") -> line.removePrefix("out_time_ms=")
            else -> return null
        }.trim().toLongOrNull() ?: return null
        if (durationUs <= 0) return null
        return (v.toDouble() / durationUs).toFloat().coerceIn(0f, 1f)
    }

    /** ffmpeg 오류 출력 끝부분을 사람이 읽을 말로. */
    fun explain(stderr: String): String {
        val t = stderr.trim()
        return when {
            t.isEmpty() -> "알 수 없는 오류"
            "No space left" in t -> "저장 공간이 모자라요. 공간을 비운 뒤 다시 해 주세요."
            "Failed to create encoder" in t || "Unknown encoder" in t || "MediaCodec" in t || "mediacodec" in t ->
                "이 휴대폰의 하드웨어 인코더가 이 크기·형식을 만들지 못했어요. ($t)"
            "Invalid data found" in t || "moov atom not found" in t -> "동영상이 손상됐거나 다 받아지지 않았어요. ($t)"
            else -> "알 수 없는 오류: $t"
        }
    }
}

/**
 * ffmpeg가 멈췄는지 본다: -progress 출력의 장 수·시간·크기가 [limitMs] 동안 그대로면 멈춘 것
 * (하드웨어 인코더가 대답하지 않을 때 ffmpeg는 같은 값만 되풀이해 적는다).
 */
class FfmpegStall(private val limitMs: Long, startMs: Long) {
    private val last = HashMap<String, String>()
    private var changedAt = startMs

    fun onLine(line: String, nowMs: Long) {
        val eq = line.indexOf('=')
        if (eq <= 0) return
        val key = line.substring(0, eq)
        if (key !in WATCHED) return
        val value = line.substring(eq + 1).trim()
        val before = last.put(key, value)
        // 처음 본 값이 0이면 아직 아무것도 만들지 못한 것이다.
        if (before != value && !(before == null && value.trimStart('0', '.').isEmpty())) changedAt = nowMs
    }

    fun stalled(nowMs: Long) = nowMs - changedAt > limitMs

    private companion object {
        val WATCHED = setOf("frame", "out_time_us", "total_size")
    }
}

/** 진행 상태 한 줄: "1초에 3.3장 · 약 1시간 23분 남음". 아직 모르면 null. */
class FfmpegStatus(private val durationUs: Long) {
    private var fps = 0.0
    private var speed = 0.0
    private var outUs = 0L

    fun onLine(line: String) {
        when {
            line.startsWith("fps=") -> fps = line.substring(4).trim().toDoubleOrNull() ?: 0.0
            line.startsWith("speed=") -> speed = line.substring(6).trim().removeSuffix("x").toDoubleOrNull() ?: 0.0
            line.startsWith("out_time_us=") -> outUs = line.substring(12).trim().toLongOrNull() ?: outUs
        }
    }

    fun text(): String? {
        val parts = mutableListOf<String>()
        if (fps > 0) parts += "1초에 ${"%.1f".format(java.util.Locale.US, fps)}장"
        if (speed > 0 && durationUs > 0 && outUs > 0) {
            val left = ((durationUs - outUs).coerceAtLeast(0) / 1_000_000.0 / speed).toLong()
            parts += when {
                left < 60 -> "1분 안에 끝나요"
                left < 3600 -> "약 ${left / 60}분 남음"
                else -> "약 ${left / 3600}시간 ${left % 3600 / 60}분 남음"
            }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}
