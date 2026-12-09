package com.subtitlemaker.app.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * 동영상의 소리를 16kHz mono 16비트 PCM 파일로 저장한다.
 * 1) 안드로이드 기본 분석기·디코더로 오디오 트랙을 하나씩 시도하고,
 * 2) 그래도 소리를 못 얻으면 Media3(ExoPlayer와 같은 분석기)로 다시 디코드한다.
 * 모두 실패하면 찾은 트랙과 방법별 실패 이유를 담아 [NoAudioTrackException]을 던진다.
 */
class AudioExtractor(private val context: Context) {

    suspend fun extract(video: File, out: File, onProgress: (Float) -> Unit): PcmFile = withContext(Dispatchers.IO) {
        val notes = mutableListOf<String>()
        val tracks = try {
            probe(video).also { t -> notes += "찾은 트랙: " + t.mimes.joinToString { m -> m ?: "?" }.ifEmpty { "없음" } }
        } catch (e: Exception) {
            notes += "기본 분석기: ${e.message ?: e.javaClass.simpleName}"
            Tracks(emptyList(), emptyList())
        }
        val mimes = tracks.mimes
        val attempts = AudioTrackSelector.candidates(mimes).map { track ->
            AudioAttempt("기본 디코더(${mimes[track]})") { write, progress -> decodeWithFramework(video, track, write, progress) }
        } + AudioAttempt("Media3") { write, progress -> Media3AudioDecoder(context).decode(video, write, progress) }
        // 꺼낸 소리가 동영상보다 훨씬 짧으면(디코더가 앞부분만 내놓는 파일) 다음 방법으로 다시 꺼낸다.
        AudioAttempts.firstUsable(attempts, out, notes, AudioAttempts.expectedSamples(tracks.durationsUs), onProgress)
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
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private companion object {
        // MediaFormat.KEY_ENCODER_DELAY/PADDING은 API 29부터 상수로 있다. 값은 그 전부터 같은 이름으로 쓰였다.
        const val KEY_ENCODER_DELAY = "encoder-delay"
        const val KEY_ENCODER_PADDING = "encoder-padding"
    }
}
