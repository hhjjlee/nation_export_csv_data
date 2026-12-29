package com.subtitlemaker.desktop.player

import com.subtitlemaker.desktop.ffmpeg.ChildProcesses
import com.subtitlemaker.desktop.ffmpeg.FfmpegTools
import java.awt.image.BufferedImage
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 편집 화면의 미리보기. ffmpeg가 작게 줄인 화면(초당 [FPS]장)과 소리를 풀어 주면 그대로 보여 주고 들려준다.
 * 재생 위치는 소리 장치가 실제로 내보낸 양으로 재고, 소리 장치가 없으면(또는 소리 트랙이 없으면) 시계로 잰다.
 * 위치를 옮기면 그 자리부터 ffmpeg를 새로 띄운다.
 */
class PreviewPlayer(private val tools: FfmpegTools, private val video: File, private val scope: CoroutineScope) {
    private val _frame = MutableStateFlow<BufferedImage?>(null)
    private val _position = MutableStateFlow(0L)
    private val _duration = MutableStateFlow(0L)
    private val _playing = MutableStateFlow(false)
    val frame: StateFlow<BufferedImage?> = _frame
    val position: StateFlow<Long> = _position
    val durationMs: StateFlow<Long> = _duration
    val playing: StateFlow<Boolean> = _playing

    private val lock = Mutex()
    private var width = PREVIEW_WIDTH
    private var height = PREVIEW_WIDTH * 9 / 16
    private var hasAudio = false
    private var playJob: Job? = null

    @Volatile
    private var processes: List<Process> = emptyList()

    @Volatile
    private var line: SourceDataLine? = null

    /** 사용자가 멈추는 중이면 true: 재생 쪽은 위치를 건드리지 않고 그냥 끝난다. */
    @Volatile
    private var stopping = false

    /** 길이·화면 크기를 알아내고 첫 화면을 보여 준다. 열 수 없으면 아무것도 보이지 않는다. */
    suspend fun open() {
        val (info, _) = tools.probe(video)
        if (info != null) {
            _duration.value = info.durationMs ?: 0
            hasAudio = info.audioStreams > 0
            val w = info.width
            val h = info.height
            if (w != null && h != null && w > 0 && h > 0) height = ((PREVIEW_WIDTH.toDouble() * h / w / 2).roundToInt() * 2).coerceAtLeast(2)
        }
        seek(0)
    }

    /** [ms]로 옮기고 그 장면을 보여 준다. 재생 중이었으면 거기서 이어서 재생한다. */
    suspend fun seek(ms: Long) {
        val wasPlaying = _playing.value
        stop()
        val target = clamp(ms)
        _position.value = target
        grab(target)?.let { _frame.value = it }
        if (wasPlaying) play()
    }

    fun play() {
        if (_playing.value) return
        if (_duration.value > 0 && _position.value >= _duration.value - 50) return
        _playing.value = true
        playJob = scope.launch(Dispatchers.IO) { playFrom(_position.value) }
    }

    suspend fun pause() = stop()

    suspend fun toggle() = if (_playing.value) pause() else play()

    suspend fun close() = stop()

    private suspend fun stop() = lock.withLock {
        val job = playJob
        playJob = null
        stopping = true
        kill()
        job?.join()
        stopping = false
        _playing.value = false
    }

    private fun kill() {
        processes.forEach { it.destroyForcibly() }
        processes = emptyList()
        line?.let {
            try {
                it.stop()
                it.flush()
                it.close()
            } catch (_: Exception) {
            }
        }
        line = null
    }

    private fun clamp(ms: Long): Long = if (_duration.value > 0) ms.coerceIn(0, _duration.value) else ms.coerceAtLeast(0)

    private fun seconds(ms: Long) = String.format(Locale.ROOT, "%.3f", ms / 1000.0)

    private fun start(args: List<String>): Process {
        val p = ChildProcesses.start(ProcessBuilder(listOf(tools.ffmpeg.path, "-nostdin", "-v", "error") + args).redirectError(ProcessBuilder.Redirect.DISCARD))
        processes = processes + p
        return p
    }

    /** [ms] 위치의 한 장면. */
    private suspend fun grab(ms: Long): BufferedImage? = withContext(Dispatchers.IO) {
        val p = ChildProcesses.start(
            ProcessBuilder(
                listOf(tools.ffmpeg.path, "-nostdin", "-v", "error", "-ss", seconds(ms), "-i", video.path, "-an", "-sn", "-frames:v", "1") +
                    videoOut(),
            ).redirectError(ProcessBuilder.Redirect.DISCARD),
        )
        try {
            readFrame(p.inputStream)
        } finally {
            p.destroyForcibly()
        }
    }

    private fun videoOut() = listOf("-vf", "scale=$width:$height", "-f", "rawvideo", "-pix_fmt", "bgra", "pipe:1")

    private fun readFrame(input: InputStream): BufferedImage? {
        val bytes = input.readNBytes(width * height * 4)
        if (bytes.size < width * height * 4) return null
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val ints = IntArray(width * height)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(ints)
        img.setRGB(0, 0, width, height, ints, 0, width)
        return img
    }

    private suspend fun playFrom(startMs: Long) {
        val video = start(listOf("-ss", seconds(startMs), "-i", video.path, "-an", "-sn", "-vf", "fps=$FPS,scale=$width:$height", "-f", "rawvideo", "-pix_fmt", "bgra", "pipe:1"))
        val clock = startAudio(startMs)
        try {
            var i = 0
            while (scope.isActive && _playing.value) {
                val img = readFrame(video.inputStream) ?: break
                val due = startMs + i * 1000L / FPS
                i++
                var now = clock()
                if (now < due) {
                    delay(due - now)
                    now = clock()
                }
                // 늦은 장면은 건너뛴다(화면이 소리보다 뒤처지지 않게).
                if (now - due <= 2 * 1000L / FPS) _frame.value = img
                _position.value = clamp(now)
            }
            if (stopping) return
            // 영상 끝까지 왔다: 남은 소리를 마저 내보낸 뒤 끝 위치에서 멈춘다.
            line?.drain()
            _position.value = clamp(maxOf(clock(), _position.value))
        } catch (_: Exception) {
        } finally {
            if (!stopping) {
                kill()
                _playing.value = false
            }
        }
    }

    /**
     * 소리를 내보내기 시작하고, 재생 위치를 재는 시계를 돌려준다. 소리가 없으면 벽시계로 잰다. 소리가 영상보다 먼저 끝나면
     * 그 지점부터 벽시계로 이어 재서, 화면이 소리 끝에서 멈춰 보이지 않게 한다.
     */
    private fun startAudio(startMs: Long): () -> Long {
        val t0 = System.nanoTime()
        val wall = { startMs + (System.nanoTime() - t0) / 1_000_000 }
        if (!hasAudio) return wall
        val format = AudioFormat(RATE.toFloat(), 16, 2, true, false)
        val out = try {
            AudioSystem.getSourceDataLine(format).apply { open(format, RATE * 4 / 5) }
        } catch (_: Exception) {
            return wall
        }
        line = out
        val audio = start(listOf("-ss", seconds(startMs), "-i", video.path, "-vn", "-sn", "-ac", "2", "-ar", "$RATE", "-f", "s16le", "pipe:1"))
        out.start()
        val clock = PlaybackClock()
        thread(isDaemon = true, name = "preview-audio") {
            try {
                val buf = ByteArray(RATE)
                while (true) {
                    val n = audio.inputStream.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n - n % 4)
                }
                out.drain()
            } catch (_: Exception) {
            } finally {
                // 소리가 다 끝났다: 이 지점부터는 벽시계로 이어 잰다.
                clock.audioEnded(startMs + out.longFramePosition * 1000 / RATE)
            }
        }
        return { clock.now(startMs + out.longFramePosition * 1000 / RATE) }
    }

    companion object {
        const val PREVIEW_WIDTH = 640
        const val FPS = 12
        private const val RATE = 44100
    }
}
