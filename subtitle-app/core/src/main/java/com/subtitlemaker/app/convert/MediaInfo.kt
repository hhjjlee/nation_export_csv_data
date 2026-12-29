package com.subtitlemaker.app.convert

/** 동영상·소리 파일의 구성(앱 안 FFmpeg가 읽은 것). [rotation]: 시계 방향 도(0·90·180·270). */
data class VideoInfo(val codec: String, val width: Int, val height: Int, val rotation: Int, val fps: Double) {
    /** 화면에 보이는 가로×세로(돌림 반영). */
    val displaySize: Pair<Int, Int> get() = if (rotation == 90 || rotation == 270) height to width else width to height
}

data class AudioInfo(val codec: String, val sampleRate: Int, val channels: Int)

data class MediaInfo(val format: String, val durationUs: Long, val video: VideoInfo?, val audio: AudioInfo?)

object MediaProbe {
    /** 네이티브 ffaudio_probe가 적은 "키=값" 줄들을 읽는다. 오류 줄이거나 형식을 모르면 null. */
    fun parse(text: String): MediaInfo? {
        val map = text.lineSequence().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }.toMap()
        if ("error" in map) return null
        val format = map["format"] ?: return null
        val video = map["video"]?.split(' ')?.let { p ->
            val (w, h) = p.getOrNull(1)?.split('x')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 } ?: listOf(0, 0)
            val rot = p.firstOrNull { it.startsWith("rot=") }?.removePrefix("rot=")?.toIntOrNull() ?: 0
            val fps = p.firstOrNull { it.startsWith("fps=") }?.removePrefix("fps=")?.toDoubleOrNull() ?: 0.0
            VideoInfo(p[0], w, h, ((rot % 360) + 360) % 360, fps)
        }
        val audio = map["audio"]?.split(' ')?.let { p -> AudioInfo(p[0], p.getOrNull(1)?.toIntOrNull() ?: 0, p.getOrNull(2)?.toIntOrNull() ?: 0) }
        return MediaInfo(format, map["duration_us"]?.toLongOrNull() ?: 0, video, audio)
    }
}

/** 앱 안 플레이어(Media3)와 자막 입히기(Transformer)가 그대로 다룰 수 있는지. */
object Playability {
    private val VIDEO = setOf("h264", "hevc", "vp8", "vp9", "av1", "mpeg4", "h263")
    private val AUDIO = setOf("aac", "mp3", "opus", "vorbis", "flac", "ac3", "eac3", "pcm_s16le", "pcm_s16be", "pcm_u8", "pcm_f32le", "amr_nb", "amr_wb", "alac")
    private val CONTAINERS = listOf("mov", "mp4", "matroska", "webm", "avi", "mpegts", "mpeg", "flv", "ogg")

    fun needsConversion(info: MediaInfo): Boolean {
        val containerOk = info.format.split(',').any { it in CONTAINERS }
        val videoOk = info.video == null || info.video.codec in VIDEO
        val audioOk = info.audio == null || info.audio.codec in AUDIO || info.audio.codec.startsWith("pcm_")
        return !(containerOk && videoOk && audioOk)
    }
}

/** 선명하게 키우기: 짧은 변을 [target]으로(비율 유지, 짝수, 긴 변은 3840까지). 이미 그 이상이면 null(줄이지 않는다). */
object Upscale {
    const val MAX_LONG = 3840
    val TARGETS = listOf(1080, 1440, 2160)

    fun size(width: Int, height: Int, target: Int): Pair<Int, Int>? {
        val short = minOf(width, height)
        val long = maxOf(width, height)
        if (short <= 0 || short >= target) return null
        var s = target.toDouble()
        var l = long * s / short
        if (l > MAX_LONG) {
            s = s * MAX_LONG / l
            l = MAX_LONG.toDouble()
        }
        if (s <= short) return null
        // 반올림한 뒤 짝수로 내린다(인코더는 짝수 크기만 받는다).
        val even = { v: Double -> (Math.round(v).toInt() / 2) * 2 }
        val (ls, ss) = even(l) to even(s)
        return if (width >= height) ls to ss else ss to ls
    }
}
