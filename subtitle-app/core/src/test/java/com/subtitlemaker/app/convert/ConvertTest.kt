package com.subtitlemaker.app.convert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaProbeTest {
    @Test fun parsesProbeText() {
        val info = MediaProbe.parse("format=asf\nduration_us=10092000\nvideo=wmv3 640x480 rot=-90 fps=29.970\naudio=wmav2 44100 2\n")!!
        assertEquals("asf", info.format)
        assertEquals(10_092_000L, info.durationUs)
        assertEquals(VideoInfo("wmv3", 640, 480, 270, 29.97), info.video)
        assertEquals(AudioInfo("wmav2", 44100, 2), info.audio)
        assertEquals(480 to 640, info.video!!.displaySize)
    }

    @Test fun audioOnlyAndErrors() {
        assertNull(MediaProbe.parse("format=mp3\nduration_us=0\naudio=mp3 44100 2\n")!!.video)
        assertNull(MediaProbe.parse("error=open failed: No such file"))
        assertNull(MediaProbe.parse(""))
    }
}

class PlayabilityTest {
    private fun info(format: String, v: String?, a: String?) =
        MediaInfo(format, 1_000_000, v?.let { VideoInfo(it, 640, 480, 0, 30.0) }, a?.let { AudioInfo(it, 44100, 2) })

    @Test fun wmvAndRealMediaNeedConversion() {
        assertTrue(Playability.needsConversion(info("asf", "wmv3", "wmav2")))
        assertTrue(Playability.needsConversion(info("rm", "rv40", "cook")))
        assertTrue(Playability.needsConversion(info("avi", "msmpeg4v3", "mp3")))
        assertTrue(Playability.needsConversion(info("matroska,webm", "h264", "wmav2")))
    }

    @Test fun commonFilesPlay() {
        assertFalse(Playability.needsConversion(info("mov,mp4,m4a,3gp,3g2,mj2", "h264", "aac")))
        assertFalse(Playability.needsConversion(info("matroska,webm", "hevc", "opus")))
        assertFalse(Playability.needsConversion(info("avi", "mpeg4", "mp3")))
        assertFalse(Playability.needsConversion(info("mov,mp4,m4a,3gp,3g2,mj2", "h264", null)))
    }
}

class UpscaleTest {
    @Test fun keepsAspectEvenSizes() {
        assertEquals(1920 to 1080, Upscale.size(1280, 720, 1080))
        assertEquals(1080 to 1920, Upscale.size(720, 1280, 1080))
        assertEquals(3840 to 2160, Upscale.size(1280, 720, 2160))
        assertEquals(1440 to 1080, Upscale.size(640, 480, 1080))
        // 홀수가 되면 짝수로.
        assertEquals(1918 to 1080, Upscale.size(853, 480, 1080))
    }

    @Test fun longSideCappedAt3840() {
        // 21:9 → 짧은 변 2160이면 긴 변 5040: 3840에 맞춰 줄인다.
        assertEquals(3840 to 1646, Upscale.size(2520, 1080, 2160))
    }

    @Test fun neverShrinks() {
        assertNull(Upscale.size(1920, 1080, 1080))
        assertNull(Upscale.size(3840, 2160, 1440))
    }
}

class FfmpegArgsTest {
    private val wmv = MediaInfo("asf", 60_000_000, VideoInfo("wmv3", 640, 480, 0, 29.97), AudioInfo("wmav2", 44100, 2))
    private val mp4 = MediaInfo("mov,mp4,m4a,3gp,3g2,mj2", 60_000_000, VideoInfo("h264", 1280, 720, 0, 30.0), AudioInfo("aac", 48000, 2))

    private fun args(info: MediaInfo, c: VideoContainer, fast: Boolean = true, up: Int? = null, enc: Int = 0) =
        FfmpegArgs.video("in", "out", info, VideoOptions(c, fast, up), FfmpegArgs.videoEncoders(c)[enc]).joinToString(" ")

    @Test fun wmvToMp4_hardwareH264AndAac() {
        val a = args(wmv, VideoContainer.MP4)
        assertTrue(a, a.startsWith("-hide_banner -nostdin -y -nostats -loglevel error -progress pipe:1 -i in"))
        assertTrue(a, " -map 0:v:0 -map 0:a:0? " in " $a ")
        assertTrue(a, "-c:v h264_mediacodec" in a)
        assertTrue(a, "-pix_fmt nv12" in a)
        assertTrue(a, "-b:v " in a)
        assertTrue(a, "-c:a aac -b:a 192k" in a)
        assertTrue(a, "-movflags +faststart" in a)
        assertTrue(a, a.endsWith("-f mp4 out"))
        assertTrue(a, "-sn -dn" in a)
    }

    @Test fun compatibleMp4_isCopiedWhenFast() {
        val a = args(mp4, VideoContainer.MKV)
        assertTrue(a, "-c:v copy" in a)
        assertTrue(a, "-c:a copy" in a)
        assertTrue(a, a.endsWith("-f matroska out"))
        assertTrue("-c:v h264_mediacodec" in args(mp4, VideoContainer.MKV, fast = false))
    }

    @Test fun upscale_lanczosAndSharpen() {
        val a = args(mp4, VideoContainer.MP4, up = 2160)
        assertTrue(a, "-vf scale=3840:2160:flags=lanczos,unsharp=5:5:0.6:5:5:0.0,setsar=1" in a)
        assertTrue(a, "-c:v h264_mediacodec" in a)
        // 소리는 그대로 복사.
        assertTrue(a, "-c:a copy" in a)
    }

    @Test fun webm_vp9AndOpus() {
        val a = args(mp4, VideoContainer.WEBM)
        assertTrue(a, "-c:v vp9_mediacodec" in a)
        assertTrue(a, "-c:a opus -strict -2 -b:a 128k -ar 48000 -ac 2" in a)
        assertTrue(a, a.endsWith("-f webm out"))
        assertEquals(listOf("vp9_mediacodec", "vp8_mediacodec"), FfmpegArgs.videoEncoders(VideoContainer.WEBM))
    }

    @Test fun avi_mp3Audio_andSoftwareFallback() {
        val a = args(wmv, VideoContainer.AVI, enc = 1)
        assertTrue(a, "-c:v mpeg4 -q:v 3 -pix_fmt yuv420p" in a)
        assertTrue(a, "-c:a libmp3lame -b:a 192k" in a)
        assertEquals(listOf("h264_mediacodec", "hevc_mediacodec", "mpeg4"), FfmpegArgs.videoEncoders(VideoContainer.MP4))
    }

    @Test fun bitrateGrowsWithSize() {
        assertTrue(FfmpegArgs.bitrate(3840, 2160, 30.0) > FfmpegArgs.bitrate(1920, 1080, 30.0))
        assertEquals(1_000_000L, FfmpegArgs.bitrate(160, 120, 15.0))
        assertEquals(60_000_000L, FfmpegArgs.bitrate(7680, 4320, 120.0))
    }

    @Test fun audioFormats() {
        fun a(f: AudioFormat, info: MediaInfo = wmv, fast: Boolean = true) = FfmpegArgs.audio("in", "out", info, f, fast).joinToString(" ")
        assertTrue(a(AudioFormat.MP3).contains("-vn -sn -dn -map 0:a:0 -c:a libmp3lame -q:a 2 -f mp3 out"))
        assertTrue(a(AudioFormat.M4A).contains("-c:a aac -b:a 192k -f ipod out"))
        assertTrue(a(AudioFormat.M4A, mp4).contains("-c:a copy -f ipod out"))
        assertTrue(a(AudioFormat.M4A, mp4, fast = false).contains("-c:a aac"))
        assertTrue(a(AudioFormat.WAV).contains("-c:a pcm_s16le -f wav out"))
        assertTrue(a(AudioFormat.FLAC).contains("-c:a flac -f flac out"))
    }
}

class FfmpegProgressTest {
    @Test fun readsOutTime() {
        assertEquals(0.5f, FfmpegProgress.of("out_time_us=30000000", 60_000_000)!!, 0.0001f)
        assertEquals(0.25f, FfmpegProgress.of("out_time_ms=15000000", 60_000_000)!!, 0.0001f)
        assertEquals(1f, FfmpegProgress.of("progress=end", 60_000_000))
        assertNull(FfmpegProgress.of("out_time_us=N/A", 60_000_000))
        assertNull(FfmpegProgress.of("bitrate=100kbits/s", 60_000_000))
        assertNull(FfmpegProgress.of("out_time_us=5", 0))
        assertEquals(1f, FfmpegProgress.of("out_time_us=90000000", 60_000_000))
    }

    @Test fun explainsCommonFailures() {
        assertTrue(FfmpegProgress.explain("Failed to create encoder for type video/avc").contains("하드웨어"))
        assertTrue(FfmpegProgress.explain("Error writing: No space left on device").contains("저장 공간"))
        assertTrue(FfmpegProgress.explain("in: Invalid data found when processing input").contains("손상"))
        assertEquals("알 수 없는 오류: boom", FfmpegProgress.explain("boom"))
        assertEquals("알 수 없는 오류", FfmpegProgress.explain(""))
    }
}
