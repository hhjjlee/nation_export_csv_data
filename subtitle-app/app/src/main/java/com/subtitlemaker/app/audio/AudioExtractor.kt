package com.subtitlemaker.app.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.subtitlemaker.app.video.AudioEs
import com.subtitlemaker.app.video.Avi
import com.subtitlemaker.app.video.ChannelByteReader
import com.subtitlemaker.app.video.MpegPs
import com.subtitlemaker.app.video.MpegTs
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 동영상의 소리를 16kHz mono 16비트 PCM 파일로 저장한다.
 * 1) 안드로이드 기본 분석기·디코더로 오디오 트랙을 하나씩 시도하고,
 * 2) MPEG-TS·MPEG-PS면(목차가 없거나, 앞에 다른 데이터가 붙었거나, H.264+AAC PS처럼 분석기가 모르는 조합이라 못 읽어도)
 *    소리 패킷을 직접 골라 꺼내 디코드하고, AVI면(뒤가 잘렸거나 중간이 0으로 채워져 기본 분석기가 앞 몇 초만 내놓아도)
 *    소리 청크를 처음부터 끝까지 직접 꺼내 디코드하고,
 * 3) 그래도 소리를 못 얻으면 Media3(ExoPlayer와 같은 분석기)로 다시 디코드하고,
 * 4) 마지막으로 앱에 넣은 FFmpeg(소리만)로 푼다(WMV의 WMA처럼 휴대폰에 디코더가 없는 형식).
 * 모두 실패하면 찾은 트랙과 방법별 실패 이유를 담아 [NoAudioTrackException]을 던진다.
 */
class AudioExtractor(private val context: Context) {

    /**
     * [onReport]로 어떻게 꺼냈는지(방법·길이·기대 길이·진단 메모)를 알린다. 소리가 일부만 나왔을 때 이유를 보여 주는 데 쓴다.
     */
    suspend fun extract(
        video: File,
        out: File,
        onProgress: (Float) -> Unit,
        onReport: (AudioReport) -> Unit = {},
    ): PcmFile = withContext(Dispatchers.IO) {
        val notes = mutableListOf<String>()
        val tracks = try {
            probe(video).also { t -> notes += "찾은 트랙: " + t.mimes.joinToString { m -> m ?: "?" }.ifEmpty { "없음" } }
        } catch (e: Exception) {
            notes += "기본 분석기: ${e.message ?: e.javaClass.simpleName}"
            Tracks(emptyList(), emptyList())
        }
        val mimes = tracks.mimes
        // TS·PS면 처음과 끝의 재생 시각(PTS)으로, AVI면 머리말의 프레임 수로 길이를 직접 잰다. 목차가 없거나 깨져 기본
        // 분석기·플레이어가 길이를 모르는 파일에서도 "소리를 끝까지 꺼냈는지" 판단할 수 있다(모르면 잘린 소리를 그대로
        // 받아들여 앞부분 자막만 생긴다).
        val (stream, spanUs) = runCatching {
            ChannelByteReader.open(video).use { r ->
                val avi = Avi.read(r)
                val ts = if (avi == null) MpegTs.layout(r) else null
                val ps = if (avi == null && ts == null) MpegPs.find(r) else null
                when {
                    avi != null -> "AVI" to avi.durationUs
                    ts != null -> "TS" to runCatching { MpegTs.timeSpanUs(r, ts) }.getOrNull()
                    ps != null -> "PS" to runCatching { MpegPs.timeSpanUs(r, ps) }.getOrNull()
                    else -> null to null
                }
            }
        }.getOrDefault(null to null)
        if (spanUs != null) notes += (if (stream == "AVI") "AVI 머리말 기준 길이: " else "재생 시각 기준 길이: ") + seconds(spanUs)
        val salvageNotes = mutableListOf<String>()
        val attempts = AudioTrackSelector.candidates(mimes).map { track ->
            AudioAttempt("기본 디코더(${mimes[track]})") { write, progress -> decodeWithFramework(video, track, write, progress) }
        } + listOfNotNull(
            stream?.let { kind ->
                AudioAttempt("$kind 직접 분리") { write, progress -> decodeSalvagedAudio(video, kind, salvageNotes, write, progress) }
            },
        ) + AudioAttempt("Media3") { write, progress -> Media3AudioDecoder(context).decode(video, write, progress) } +
            // 마지막 방법: 앱에 넣은 FFmpeg(소리만). WMV/ASF의 WMA처럼 휴대폰에 디코더가 없는 형식도 푼다.
            AudioAttempt("FFmpeg") { write, progress -> FfmpegAudio.decode(video, write, progress) }
        // 손상된(또는 재편집된) 일부 MP4는 기본 분석기가 오디오 트랙 길이를 못 읽거나 짧게 읽는다.
        // 플레이어(ExoPlayer)가 실제로 읽는 재생 길이를 함께 후보로 줘서, 그런 파일에서도 "끝까지 꺼냈는지"를 제대로 판단한다.
        val playerDurationUs = probeContainerDurationUs(video)
        if (playerDurationUs != null) notes += "영상 길이(플레이어 기준): ${seconds(playerDurationUs)}"
        // 플레이어도 못 여는 형식(WMV 등)이면 FFmpeg가 읽은 컨테이너 길이로 "끝까지 꺼냈는지" 판단한다.
        val ffmpegDurationUs = if (playerDurationUs == null && spanUs == null) FfmpegAudio.durationUs(video) else null
        if (ffmpegDurationUs != null) notes += "영상 길이(FFmpeg 기준): ${seconds(ffmpegDurationUs)}"
        val expected = AudioAttempts.expectedSamples(tracks.durationsUs + listOfNotNull(playerDurationUs, spanUs, ffmpegDurationUs))
            ?: AudioAttempts.samplesForFileSize(video.length()).takeIf { it >= AudioAttempts.MIN_SAMPLES }?.also {
                notes += "영상 길이를 알 수 없어 파일 크기로 최소 ${seconds(it * 1_000_000 / TARGET_RATE)}로 잡았어요"
            }
        AudioAttempts.firstUsable(attempts, out, notes, expected, onProgress) { pick ->
            val extra = if (pick.method.endsWith("직접 분리")) salvageNotes else emptyList()
            onReport(
                AudioReport(
                    method = pick.method,
                    audioMs = pick.samples * 1000 / TARGET_RATE,
                    videoMs = pick.expectedSamples?.let { it * 1000 / TARGET_RATE },
                    notes = pick.notes + extra,
                ),
            )
        }
    }

    private fun seconds(us: Long): String {
        val s = us / 1_000_000
        return if (s >= 60) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else "${s}초"
    }

    /**
     * ExoPlayer(Media3)가 읽어 내는 실제 재생 길이(마이크로초). 편집 화면의 플레이어가 이 동영상의 길이를
     * 정확히 보여 주는 것과 같은 길로 구하므로, 기본 분석기보다 믿을 만하다. 5초 안에 못 구하면 null.
     */
    @OptIn(UnstableApi::class)
    private suspend fun probeContainerDurationUs(video: File): Long? = withTimeoutOrNull(5_000) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Long?> { cont ->
                val player = ExoPlayer.Builder(context).build()
                var finished = false
                fun finish(value: Long?) {
                    if (finished) return
                    finished = true
                    player.release()
                    if (cont.isActive) cont.resume(value)
                }
                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_READY) {
                            val d = player.duration
                            finish((d * 1000L).takeIf { d > 0 && d != C.TIME_UNSET })
                        }
                    }
                    override fun onPlayerError(error: PlaybackException) = finish(null)
                })
                player.setMediaItem(MediaItem.fromUri(Uri.fromFile(video)))
                player.prepare()
                cont.invokeOnCancellation { player.release() }
            }
        }
    }

    /**
     * TS·PS·AVI([kind])에서 소리 스트림만 임시 조각 파일로 꺼내(진행률 앞 절반) 차례로 디코드한다(뒤 절반). AAC·MP3는 기본
     * 디코더, AC3·E-AC3는 Media3로 읽는다. 조각이 재생 시각상 뒤에서 시작하면(빈 구간) 그만큼 무음을 넣어 뒤 자막이
     * 앞당겨지지 않게 한다. 한 조각이 깨져도 나머지는 계속 풀고, 모든 조각이 실패할 때만 실패한다.
     * 꺼낼 소리가 없으면 스트림 구성(목차·형식·암호화 여부) 설명이 실패 이유가 된다. 진단 메모는 [notes]에 담는다.
     */
    private suspend fun decodeSalvagedAudio(
        video: File,
        kind: String,
        notes: MutableList<String>,
        write: (ShortArray) -> Unit,
        onProgress: (Float) -> Unit,
    ) {
        val job = currentCoroutineContext()
        val half: (Float) -> Unit = { onProgress(it * 0.5f) }
        val checkActive = { job.ensureActive() }
        val es = ChannelByteReader.open(video).use { r ->
            when (kind) {
                "TS" -> MpegTs.extractAudio(r, context.cacheDir, half, checkActive)
                "PS" -> MpegPs.extractAudio(r, context.cacheDir, half, checkActive)
                else -> Avi.extractAudio(r, context.cacheDir, half, checkActive)
            }
        }
        notes.clear()
        notes += es.notes
        try {
            val total = maxOf(1L, es.segments.sumOf { it.file.length() })
            var doneBytes = 0L
            var samples = 0L
            val failures = mutableListOf<String>()
            val counting: (ShortArray) -> Unit = { s ->
                write(s)
                samples += s.size
            }
            for ((i, seg) in es.segments.withIndex()) {
                job.ensureActive()
                seg.startUs?.let { startUs ->
                    val target = startUs * TARGET_RATE / 1_000_000
                    if (target > samples) writeSilence(target - samples, counting)
                }
                val base = doneBytes.toFloat() / total
                val share = seg.file.length().toFloat() / total
                val part: (Float) -> Unit = { onProgress(0.5f + (base + it * share) * 0.5f) }
                try {
                    when (seg.audio) {
                        AudioEs.AAC, AudioEs.MPEG -> decodeWithFramework(seg.file, 0, counting, part)
                        else -> Media3AudioDecoder(context).decode(seg.file, counting, part)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures += "조각 ${i + 1}/${es.segments.size}: ${e.message ?: e.javaClass.simpleName}"
                }
                doneBytes += seg.file.length()
            }
            if (failures.size == es.segments.size) throw IOException(failures.joinToString("; "))
            if (failures.isNotEmpty()) notes += "풀지 못한 소리 조각 ${failures.size}곳: " + failures.take(3).joinToString("; ")
            onProgress(1f)
        } finally {
            es.delete()
        }
    }

    /** [count]샘플의 무음을 10초씩 나눠 쓴다. */
    private fun writeSilence(count: Long, write: (ShortArray) -> Unit) {
        var left = count
        val block = ShortArray(10 * TARGET_RATE)
        while (left > 0) {
            val n = minOf(left, block.size.toLong()).toInt()
            write(if (n == block.size) block else ShortArray(n))
            left -= n
        }
    }

    private class Tracks(val mimes: List<String?>, val durationsUs: List<Long>)

    private fun probe(video: File): Tracks {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(video.absolutePath)
            val formats = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            return Tracks(
                formats.map { it.getString(MediaFormat.KEY_MIME) },
                formats.map { if (it.containsKey(MediaFormat.KEY_DURATION)) it.getLong(MediaFormat.KEY_DURATION) else 0L },
            )
        } finally {
            extractor.release()
        }
    }

    private suspend fun decodeWithFramework(video: File, track: Int, write: (ShortArray) -> Unit, onProgress: (Float) -> Unit) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(video.absolutePath)
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            // 편집 목록(elst)이 이상한 MP4는 encoder-delay/padding 값이 커서 디코더가 소리를 전부 잘라 내기도 한다.
            // 받아쓰기에는 앞뒤 수십 ms가 상관없으므로 자르지 않게 한다.
            format.setInteger(KEY_ENCODER_DELAY, 0)
            format.setInteger(KEY_ENCODER_PADDING, 0)
            val decoder = try {
                MediaCodec.createDecoderByType(mime).also { it.configure(format, null, null, 0) }
            } catch (e: Exception) {
                throw IOException("지원하지 않는 오디오 형식입니다: $mime", e)
            }
            codec = decoder
            decoder.start()

            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var isFloat = false
            var resampler = StreamingResampler(rate, TARGET_RATE)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val inIndex = decoder.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buf = decoder.getInputBuffer(inIndex)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            if (durationUs > 0) onProgress((extractor.sampleTime.toFloat() / durationUs).coerceIn(0f, 1f))
                            extractor.advance()
                        }
                    }
                }
                val outIndex = decoder.dequeueOutputBuffer(info, 10_000)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = decoder.outputFormat
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        val newRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (newRate != rate) {
                            rate = newRate
                            resampler = StreamingResampler(rate, TARGET_RATE)
                        }
                        isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    outIndex >= 0 -> {
                        if (info.size > 0) {
                            val ob = decoder.getOutputBuffer(outIndex)!!.order(ByteOrder.nativeOrder())
                            ob.position(info.offset).limit(info.offset + info.size)
                            val interleaved = if (isFloat) {
                                val f = FloatArray(info.size / 4).also { ob.asFloatBuffer().get(it) }
                                Pcm.floatToShort(f)
                            } else {
                                ShortArray(info.size / 2).also { ob.asShortBuffer().get(it) }
                            }
                            write(resampler.process(Pcm.downmixToMono(interleaved, channels)))
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            write(resampler.flush())
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            try {
                codec?.release()
            } catch (_: Exception) {
            }
            extractor.release()
        }
    }

    private companion object {
        // MediaFormat.KEY_ENCODER_DELAY/PADDING은 API 29부터 상수로 있다. 값은 그 전부터 같은 이름으로 쓰였다.
        const val KEY_ENCODER_DELAY = "encoder-delay"
        const val KEY_ENCODER_PADDING = "encoder-padding"
    }
}
