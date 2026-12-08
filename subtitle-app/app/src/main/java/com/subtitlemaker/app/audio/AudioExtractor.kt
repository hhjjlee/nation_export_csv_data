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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 동영상의 첫 오디오 트랙을 디코드해 16kHz mono 16비트 PCM 파일로 저장한다. */
class AudioExtractor(@Suppress("unused") private val context: Context) {

    suspend fun extract(video: File, out: File, onProgress: (Float) -> Unit): PcmFile = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val part = File(out.parentFile, out.name + ".part")
        try {
            extractor.setDataSource(video.absolutePath)
            val mimes = (0 until extractor.trackCount).map { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
            val track = AudioTrackSelector.select(mimes) ?: throw NoAudioTrackException()
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val mime = format.getString(MediaFormat.KEY_MIME)!!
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

            PcmFile.writer(part).use { writer ->
                while (!outputDone) {
                    coroutineContext.ensureActive()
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
                                writer.write(resampler.process(Pcm.downmixToMono(interleaved, channels)))
                            }
                            decoder.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        }
                    }
                }
                writer.write(resampler.flush())
            }
            if (!part.renameTo(out)) throw IOException("PCM 파일을 저장하지 못했습니다.")
            onProgress(1f)
            PcmFile(out)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
            part.delete()
        }
    }
}
