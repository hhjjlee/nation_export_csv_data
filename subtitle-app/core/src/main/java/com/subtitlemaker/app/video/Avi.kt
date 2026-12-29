package com.subtitlemaker.app.video

import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.abs

/**
 * AVI 머리말의 스트림 하나(strl). [index]는 movi 안 청크 이름의 앞 두 자리(01wb의 01)다. [scale]/[rate]는 한 단위의
 * 길이(초), [start]는 늦게 시작하는 단위 수, [length]는 전체 단위 수(영상이면 프레임 수)다. 소리면 [formatTag]
 * (WAVEFORMATEX의 형식 번호)와 [avgBytesPerSec]가 있다.
 */
class AviStream(
    val index: Int,
    val type: String,
    val scale: Long,
    val rate: Long,
    val start: Long,
    val length: Long,
    val sampleSize: Long,
    val formatTag: Int?,
    val avgBytesPerSec: Long,
) {
    val label: String get() = String.format(Locale.ROOT, "%02d", index)
    val isVideo: Boolean get() = type == "vids"
    val isAudio: Boolean get() = type == "auds"

    /** 꺼내서 풀 수 있는 소리 형식. AVI 안의 AAC·WMA·PCM 등은 아직 꺼내지 않는다. */
    val audio: AudioEs?
        get() = if (!isAudio) null else when (formatTag) {
            0x0050, 0x0055 -> AudioEs.MPEG
            0x2000 -> AudioEs.AC3
            0x2001 -> AudioEs.DTS
            else -> null
        }

    val usable: Boolean get() = audio?.decodable == true

    /** 화면에 보여 줄 소리 형식 이름. */
    val formatName: String
        get() = audio?.label ?: when (formatTag) {
            0x0001 -> "PCM"
            0x0003 -> "PCM(실수)"
            0x0002, 0x0011, 0x0031 -> "ADPCM"
            0x0161, 0x0162, 0x0163 -> "WMA"
            0x00FF, 0x1600, 0x1601, 0x706D, 0x4143 -> "AAC"
            0x674F, 0x6750, 0x6751 -> "Vorbis"
            0xFFFE -> "확장 형식"
            null -> "형식 모름"
            else -> String.format(Locale.ROOT, "형식 0x%04X", formatTag)
        }

    /** 소리가 영상보다 늦게 시작하는 시간(마이크로초). */
    val startUs: Long get() = if (scale > 0 && rate > 0) (start.toDouble() * scale * 1e6 / rate).toLong() else 0L

    /**
     * 앞에서부터 [bytes]바이트([chunks]청크)를 지난 곳의 소리 시각(마이크로초, [startUs]는 빼고). 고정 비트레이트면
     * 바이트로, 가변 비트레이트(sampleSize 0: 청크 하나가 소리 프레임 하나)면 청크 수로 잰다. 모르면 null.
     */
    fun clockUs(bytes: Long, chunks: Long): Double? = when {
        scale > 0 && rate > 0 && sampleSize > 0 -> bytes.toDouble() / sampleSize * scale * 1e6 / rate
        scale > 0 && rate > 0 -> chunks.toDouble() * scale * 1e6 / rate
        avgBytesPerSec > 0 -> bytes * 1e6 / avgBytesPerSec
        else -> null
    }
}

/**
 * AVI 머리말: 스트림들, 머리말의 프레임당 마이크로초·프레임 수, OpenDML(1GB 넘는 AVI)의 전체 프레임 수(dmlh),
 * 소리·영상 청크가 시작하는 곳([moviStart]: movi 목록 안 첫 청크), 첫 RIFF가 적은 파일 끝([declaredEnd]).
 */
class AviInfo(
    val streams: List<AviStream>,
    val usPerFrame: Long,
    val mainFrames: Long,
    val dmlhFrames: Long,
    val moviStart: Long?,
    val declaredEnd: Long,
) {
    val video: AviStream? get() = streams.firstOrNull { it.isVideo }

    /** 꺼낼 소리: 풀 수 있는 형식의 첫 소리 스트림. */
    fun audio(): AviStream? = streams.firstOrNull { it.isAudio && it.usable }

    /** 영상 프레임 수. 1GB가 넘는 AVI는 머리말(avih)에 첫 부분만 적히므로 스트림 머리·dmlh 가운데 가장 큰 값을 쓴다. */
    val frames: Long get() = maxOf(mainFrames, video?.length ?: 0L, dmlhFrames)

    /** 영상 프레임 하나의 길이(마이크로초). 스트림 머리의 비율이 정확하다(머리말 값은 정수라 29.97fps에서 조금 틀린다). */
    val frameUs: Double?
        get() {
            val v = video ?: return null
            return when {
                v.scale > 0 && v.rate > 0 -> v.scale * 1e6 / v.rate
                usPerFrame > 0 -> usPerFrame.toDouble()
                else -> null
            }
        }

    /** 머리말로 잰 영상 길이(마이크로초). 모르면 null. */
    val durationUs: Long?
        get() {
            val v = video ?: return null
            if (frames <= 0) return null
            return when {
                v.scale > 0 && v.rate > 0 -> Math.round(frames.toDouble() * v.scale * 1e6 / v.rate)
                usPerFrame > 0 -> frames * usPerFrame
                else -> null
            }
        }

    /** 화면에 보여 줄 요약. */
    fun describe(): String {
        val parts = mutableListOf("AVI")
        val listed = streams.filter { it.isVideo || it.isAudio }.take(6).map { s ->
            if (s.isVideo) "영상 스트림 ${s.label}"
            else "소리 스트림 ${s.label}(${s.formatName}${if (s.usable) "" else ", 풀 수 없는 형식"})"
        }
        if (listed.isNotEmpty()) parts += listed.joinToString(", ")
        if (audio() == null) parts += "꺼낼 수 있는 소리 스트림을 찾지 못했어요"
        return parts.joinToString(". ", postfix = ".")
    }
}

/**
 * AVI에서 소리 청크만 골라 꺼낸다. 안드로이드 기본 분석기는 뒤가 잘렸거나 중간이 0으로 채워진(다운로드가 덜 된) AVI에서
 * 앞 몇 초만 내놓고 끝내고, Media3는 맨 뒤의 색인(idx1)을 찾다 실패한다. 여기서는 색인과 목록 크기를 믿지 않고
 * movi의 청크를 처음부터 파일 끝까지 차례로 읽는다. 깨진 곳은 건너뛰고 다음 온전한 청크에서 다시 잡으며, 그 뒤 소리는
 * 영상 프레임 수로 제자리를 찾아 놓는다(빠진 시간은 디코드할 때 무음으로 채운다).
 */
object Avi {
    private const val MAX_HEADER = 1L shl 20
    private const val MAX_CHUNK = 1L shl 26
    private const val REPORT_EVERY = 4L shl 20
    private const val CHAIN = 3

    /** 깨진 구간 앞뒤로 소리가 영상보다 이만큼(10초) 넘게 앞서거나 뒤처지면 머리말 값이 틀린 것으로 보고 쓰지 않는다. */
    private const val MAX_LEAD_US = 10_000_000.0

    /** AVI면 머리말, 아니면 null. */
    fun read(r: ByteReader): AviInfo? {
        val head = ByteArray(12)
        if (MpegTs.readFully(r, 0, head, 12) < 12 || fourcc(head, 0) != "RIFF" || fourcc(head, 8) != "AVI ") return null
        var hdrl: ByteArray? = null
        var movi: Long? = null
        val h = ByteArray(12)
        var pos = 12L
        var guard = 0
        while (pos + 8 <= r.size && guard++ < 10_000) {
            val n = MpegTs.readFully(r, pos, h, 12)
            if (n < 8) break
            val size = u32(h, 4)
            if (fourcc(h, 0) == "LIST" && n >= 12) {
                when (fourcc(h, 8)) {
                    "movi" -> {
                        movi = pos + 12
                        break
                    }
                    "hdrl" -> if (hdrl == null) {
                        val len = minOf(size - 4, r.size - pos - 12, MAX_HEADER).coerceAtLeast(0L).toInt()
                        hdrl = ByteArray(len).also { MpegTs.readFully(r, pos + 12, it, len) }
                    }
                }
            }
            pos += 8 + size + (size and 1)
        }
        val p = HeaderParser()
        hdrl?.let { p.list(it, 0, it.size) }
        return AviInfo(p.streams, p.usPerFrame, p.mainFrames, p.dmlhFrames, movi, 8 + u32(head, 4))
    }

    /**
     * AVI에서 풀 수 있는 첫 소리 스트림을 [dir]에 조각 파일로 꺼낸다. 깨진 구간마다 조각을 나누고, 뒤 조각의 시작 시각은
     * 영상 프레임 수로 정한다(빠진 프레임 수는 머리말의 전체 프레임 수에서, 믿을 수 없으면 구간 크기로 어림한다).
     * AVI가 아니거나 꺼낼 소리가 없으면 그 이유를 담은 [IOException]. 실패·취소되면 만든 파일을 지운다.
     */
    fun extractAudio(r: ByteReader, dir: File, onProgress: (Float) -> Unit = {}, checkActive: () -> Unit = {}): SalvagedAudio {
        val info = read(r) ?: throw IOException("AVI 머리(RIFF AVI)를 찾지 못했어요.")
        val stream = info.audio() ?: throw IOException(info.describe())
        val audio = stream.audio ?: throw IOException(info.describe())
        val start = info.moviStart ?: throw IOException(info.describe() + " 소리·영상 데이터 목록(movi)을 찾지 못했어요.")
        val sink = EsCollector(dir, "avi", audio)
        try {
            checkActive()
            val walk = Walk(r, info, stream, sink, start, onProgress, checkActive)
            walk.run()
            sink.finish()
            if (sink.written == 0L) throw IOException("AVI에서 소리 데이터를 꺼내지 못했어요(스트림 ${stream.label}).")
            val segments = walk.place(sink.segments())
            onProgress(1f)
            val notes = mutableListOf("AVI 소리 스트림 ${stream.label}(${audio.label})")
            notes += walk.stats.notes(r, "AVI")
            notes += walk.notes()
            if (r.size < walk.declaredEnd) {
                notes += "파일이 머리말에 적힌 크기(${SalvageText.bytes(walk.declaredEnd)})보다 작아요" +
                    "(${SalvageText.bytes(r.size)}): 뒤가 잘린 파일일 수 있어요"
            }
            return SalvagedAudio(segments, audio, stream.index, notes)
        } catch (e: Throwable) {
            sink.abort()
            throw e
        }
    }

    // ---- 청크 머리 ----

    private enum class Kind { ENTER, SKIP, STREAM }

    /** 청크 머리. [stream]·[suffix]는 스트림 청크(01wb 등)의 번호와 끝 두 글자. */
    private class Hdr(val kind: Kind, val id: String, val size: Long, val stream: Int = -1, val suffix: String = "")

    private fun isDigit(b: Byte) = b in '0'.code.toByte()..'9'.code.toByte()
    private fun isLower(b: Byte) = b in 'a'.code.toByte()..'z'.code.toByte()
    private fun isPrintable(b: Byte) = b in 0x20.toByte()..0x7E.toByte()

    /** 청크 머리가 시작될 수 있는 첫 글자(스트림 번호, LIST, RIFF, JUNK, idx1·ix##). */
    private fun maybeStart(b: Byte) = isDigit(b) || b == 'L'.code.toByte() || b == 'R'.code.toByte() ||
        b == 'J'.code.toByte() || b == 'i'.code.toByte()

    /** AVI movi 안에 있을 만한 청크 머리면 그 뜻, 아니면 null. [n]: 읽은 바이트 수(8 또는 12). */
    private fun parse(h: ByteArray, n: Int): Hdr? {
        val size = u32(h, 4)
        val id = fourcc(h, 0)
        return when {
            isDigit(h[0]) && isDigit(h[1]) && isLower(h[2]) && isLower(h[3]) ->
                if (size <= MAX_CHUNK) Hdr(Kind.STREAM, id, size, (h[0] - 48) * 10 + (h[1] - 48), id.substring(2)) else null
            h[0] == 'i'.code.toByte() && h[1] == 'x'.code.toByte() && isDigit(h[2]) && isDigit(h[3]) -> Hdr(Kind.SKIP, id, size)
            id == "JUNK" || id == "idx1" || id == "indx" -> Hdr(Kind.SKIP, id, size)
            id == "LIST" && n >= 12 -> {
                val type = fourcc(h, 8)
                when {
                    type == "movi" || type == "rec " -> Hdr(Kind.ENTER, id, size)
                    (8 until 12).all { isPrintable(h[it]) } -> Hdr(Kind.SKIP, id, size)
                    else -> null
                }
            }
            id == "RIFF" && n >= 12 && fourcc(h, 8) == "AVIX" -> Hdr(Kind.ENTER, id, size)
            else -> null
        }
    }

    private fun fourcc(b: ByteArray, o: Int) = String(b, o, 4, Charsets.ISO_8859_1)

    private fun u32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or ((b[o + 1].toLong() and 0xFF) shl 8) or ((b[o + 2].toLong() and 0xFF) shl 16) or
            ((b[o + 3].toLong() and 0xFF) shl 24)

    private fun u16(b: ByteArray, o: Int): Int = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    /** hdrl 목록 안의 avih·strl(strh·strf)·odml(dmlh)을 읽는다. */
    private class HeaderParser {
        val streams = mutableListOf<AviStream>()
        var usPerFrame = 0L
        var mainFrames = 0L
        var dmlhFrames = 0L

        fun list(b: ByteArray, from: Int, to: Int): Unit = chunks(b, from, to) { id, body, end ->
            when (id) {
                "avih" -> if (end - body >= 20) {
                    usPerFrame = u32(b, body)
                    mainFrames = u32(b, body + 16)
                }
                "dmlh" -> if (end - body >= 4) dmlhFrames = u32(b, body)
                "LIST" -> if (end - body >= 4) {
                    when (fourcc(b, body)) {
                        "strl" -> strl(b, body + 4, end)
                        "odml" -> list(b, body + 4, end)
                    }
                }
            }
        }

        private fun strl(b: ByteArray, from: Int, to: Int) {
            var type = "????"
            var scale = 0L
            var rate = 0L
            var start = 0L
            var length = 0L
            var sampleSize = 0L
            var tag: Int? = null
            var avg = 0L
            chunks(b, from, to) { id, body, end ->
                when (id) {
                    "strh" -> if (end - body >= 36) {
                        type = fourcc(b, body)
                        scale = u32(b, body + 20)
                        rate = u32(b, body + 24)
                        start = u32(b, body + 28)
                        length = u32(b, body + 32)
                        if (end - body >= 48) sampleSize = u32(b, body + 44)
                    }
                    "strf" -> if (end - body >= 12) {
                        tag = u16(b, body)
                        avg = u32(b, body + 8)
                    }
                }
            }
            streams += AviStream(streams.size, type, scale, rate, start, length, sampleSize, if (type == "auds") tag else null, avg)
        }

        /** [from]~[to]의 청크마다 (이름, 내용 시작, 내용 끝)을 부른다. 크기가 목록 밖으로 나가면 목록 끝에서 자른다. */
        private fun chunks(b: ByteArray, from: Int, to: Int, body: (String, Int, Int) -> Unit) {
            var p = from.toLong()
            while (p + 8 <= to) {
                val i = p.toInt()
                val size = u32(b, i + 4)
                body(fourcc(b, i), i + 8, minOf(to.toLong(), i + 8 + size).toInt())
                p += 8 + size + (size and 1)
            }
        }
    }

    // ---- movi 훑기 ----

    /** 소리 청크 하나를 꺼낸 때: 소리 시각([audioUs], 모르면 null), 그때까지 센 영상 프레임 수, 조각 번호, 그때까지의 깨진 구간 수. */
    private class Mark(val audioUs: Double?, val frames: Long, val segment: Int, val holes: Int)

    /** 깨진 구간: 크기와 그 앞 마지막 소리 청크. */
    private class Hole(val bytes: Long, val last: Mark?)

    /** 조각 하나의 첫 소리 청크와 그 앞 마지막 깨진 구간 번호(없으면 -1). */
    private class Start(val hole: Int, val first: Mark)

    private class Walk(
        private val r: ByteReader,
        private val info: AviInfo,
        private val stream: AviStream,
        private val sink: EsCollector,
        private val start: Long,
        private val onProgress: (Float) -> Unit,
        private val checkActive: () -> Unit,
    ) {
        val stats = ScanStats()
        var declaredEnd = info.declaredEnd
            private set
        private val videoIndex = info.video?.index ?: -1
        private var frames = 0L
        private var streamBytes = 0L
        private var audioBytes = 0L
        private var audioChunks = 0L
        private var truncated = false
        private var pending = true
        private var last: Mark? = null
        private val holes = mutableListOf<Hole>()
        private val starts = mutableListOf<Start>()
        private var missing: DoubleArray? = null
        private var estimated = false
        private val buf = ByteArray(64 * 1024)
        private val raw = ByteArray(12)
        private var cachedPos = -1L
        private var cached: Hdr? = null
        private var reported = start
        private val span = maxOf(1L, r.size - start)

        private fun report(pos: Long) {
            checkActive()
            onProgress(((pos - start).toFloat() / span).coerceIn(0f, 1f))
            reported = pos
        }

        fun run() {
            var pos = start
            while (pos + 8 <= r.size) {
                if (pos - reported >= REPORT_EVERY) report(pos)
                val c = header(pos) ?: lenient(pos)
                if (c == null || (c.kind != Kind.ENTER && pos + 8 + c.size > r.size)) {
                    // 깨진 곳(또는 파일 끝에서 잘린 청크): 다음 온전한 청크를 찾는다.
                    val next = resync(pos + 1)
                    if (next == null) {
                        if (c == null) stats.stoppedAt = pos else truncated = true
                        break
                    }
                    stats.skipped(pos, next)
                    holes += Hole(next - pos, last)
                    sink.cut()
                    pending = true
                    pos = next
                    continue
                }
                if (c.kind == Kind.ENTER) {
                    if (c.id == "RIFF") declaredEnd = maxOf(declaredEnd, pos + 8 + c.size)
                    pos += 12
                    continue
                }
                if (c.kind == Kind.STREAM) take(c, pos)
                pos = next(pos, c.size)
            }
            checkActive()
        }

        private fun take(c: Hdr, pos: Long) {
            streamBytes += 8 + c.size + (c.size and 1)
            if (c.stream == videoIndex && (c.suffix == "dc" || c.suffix == "db")) {
                frames++
                return
            }
            if (c.stream != stream.index || c.suffix != "wb" || c.size == 0L) return
            val a = stream.clockUs(audioBytes, audioChunks)
            if (pending) {
                starts += Start(holes.size - 1, Mark(a, frames, starts.size, holes.size))
                pending = false
            }
            last = Mark(a, frames, starts.size - 1, holes.size)
            var p = pos + 8
            var left = c.size
            while (left > 0) {
                val n = MpegTs.readFully(r, p, buf, minOf(left, buf.size.toLong()).toInt())
                if (n <= 0) break
                sink.write(buf, 0, n)
                p += n
                left -= n
            }
            audioBytes += c.size
            audioChunks++
        }

        /** [pos]의 엄격한 청크 머리. 같은 자리를 거듭 물으므로 마지막 하나를 기억한다. */
        private fun header(pos: Long): Hdr? {
            if (pos == cachedPos) return cached
            val n = MpegTs.readFully(r, pos, raw, 12)
            val c = if (n >= 8) parse(raw, n) else null
            cachedPos = pos
            cached = c
            return c
        }

        /** 모르는 이름이라도 글자로 된 이름이고, 크기가 파일 안에 들고, 바로 뒤가 올바른 청크(또는 파일 끝)면 건너뛸 청크로 본다. */
        private fun lenient(pos: Long): Hdr? {
            val h = ByteArray(8)
            if (MpegTs.readFully(r, pos, h, 8) < 8 || !(0 until 4).all { isPrintable(h[it]) }) return null
            val size = u32(h, 4)
            if (pos + 8 + size > r.size) return null
            val after = next(pos, size)
            if (after + 8 <= r.size && header(after) == null) return null
            return Hdr(Kind.SKIP, fourcc(h, 0), size)
        }

        /** 청크 다음 자리. 홀수 크기 청크 뒤에 채움 바이트를 넣지 않은 파일이면 바로 뒤에서 다음 청크가 시작한다. */
        private fun next(pos: Long, size: Long): Long {
            val padded = pos + 8 + size + (size and 1)
            if (size and 1L == 0L || padded + 8 > r.size || header(padded) != null) return padded
            return if (header(padded - 1) != null) padded - 1 else padded
        }

        /** [from]부터 파일 끝까지, 올바른 청크 머리가 [CHAIN]번 이어지는(또는 파일 끝까지 이어지는) 첫 자리. */
        private fun resync(from: Long): Long? {
            var p = from
            var rounds = 0
            while (p + 8 <= r.size) {
                if (++rounds % 64 == 0) report(p)
                val n = MpegTs.readFully(r, p, buf, minOf(buf.size.toLong(), r.size - p).toInt())
                if (n < 8) return null
                for (i in 0..n - 8) {
                    if (maybeStart(buf[i]) && chain(p + i)) return p + i
                }
                p += n - 7
            }
            return null
        }

        private fun chain(q: Long): Boolean {
            var at = q
            for (k in 0 until CHAIN) {
                if (at + 8 > r.size) return k > 0
                val c = header(at) ?: return false
                if (c.kind == Kind.ENTER) {
                    at += 12
                    continue
                }
                if (at + 8 + c.size > r.size) return true
                at = next(at, c.size)
            }
            return true
        }

        /**
         * 깨진 구간마다 빠진 영상 프레임 수. 머리말의 전체 프레임 수에서 센 프레임 수를 뺀 값을 구간 크기에 비례해 나눈다.
         * 파일 끝이 잘렸거나(그 몫도 섞인다) 구간 크기로 어림한 값과 동떨어지면 구간 크기 ÷ 프레임 하나의 평균 크기로 어림한다.
         */
        private fun missingFrames(): DoubleArray? {
            if (holes.isEmpty()) return DoubleArray(0)
            if (frames <= 0 || streamBytes <= 0) return null
            val perFrame = streamBytes.toDouble() / frames
            val holeBytes = holes.sumOf { it.bytes }.toDouble()
            val guess = holeBytes / perFrame
            val m = (info.frames - frames).toDouble()
            val useTotal = info.frames > 0 && stats.stoppedAt == null && !truncated &&
                m >= 0 && m >= guess / 2 - 25 && m <= guess * 2 + 25
            estimated = !useTotal
            return DoubleArray(holes.size) { i -> if (useTotal) m * holes[i].bytes / holeBytes else holes[i].bytes / perFrame }
        }

        /**
         * 조각마다 시작 시각을 정한다. 첫 조각은 소리 스트림의 시작 지연에서, 깨진 구간 뒤 조각은 그때까지의 영상 프레임 수
         * (빠진 프레임 포함)에 구간 앞에서 잰 "소리가 영상보다 앞선 시간"을 더해서. 영상이 없거나 프레임 길이를 모르면
         * 깨진 구간 뒤 조각은 앞 소리 바로 뒤에 잇는다(null).
         */
        fun place(segments: List<EsSegment>): List<EsSegment> {
            val miss = missingFrames()
            missing = miss
            if (segments.size != starts.size) return segments
            val fUs = info.frameUs
            val delay = stream.startUs.toDouble()
            val cum = DoubleArray(holes.size + 1)
            if (miss != null) for (i in holes.indices) cum[i + 1] = cum[i] + miss[i]
            val placed = DoubleArray(starts.size) { Double.NaN }
            for ((i, s) in starts.withIndex()) {
                placed[i] = when {
                    s.hole < 0 -> delay + (s.first.audioUs ?: 0.0)
                    fUs == null || miss == null -> Double.NaN
                    else -> (s.first.frames + cum[s.hole + 1]) * fUs + (leadBefore(holes[s.hole], placed, fUs, cum) ?: delay)
                }
            }
            return segments.mapIndexed { i, seg ->
                EsSegment(seg.file, if (placed[i].isNaN()) null else Math.round(placed[i]).coerceAtLeast(0L), seg.audio)
            }
        }

        /** 깨진 구간 바로 앞에서 소리가 영상보다 앞선 시간(마이크로초). 소리를 영상보다 미리 저장하는 파일이 있다. */
        private fun leadBefore(hole: Hole, placed: DoubleArray, fUs: Double, cum: DoubleArray): Double? {
            val l = hole.last ?: return null
            val a = l.audioUs ?: return null
            val first = starts[l.segment].first.audioUs ?: return null
            val at = placed[l.segment]
            if (at.isNaN()) return null
            val lead = at + (a - first) - (l.frames + cum[l.holes]) * fUs
            return lead.takeIf { abs(it - stream.startUs) <= MAX_LEAD_US }
        }

        fun notes(): List<String> {
            if (holes.isEmpty()) return emptyList()
            val miss = missing
            val fUs = info.frameUs
            if (miss == null || fUs == null) return listOf("영상 프레임으로 시각을 알 수 없어, 깨진 구간 뒤 소리는 앞 소리 바로 뒤에 이어 붙여요")
            val gapUs = (miss.sum() * fUs).toLong()
            return listOf(
                "깨진 구간 뒤 소리는 영상 프레임 수로 제자리를 찾고, 빠진 곳(모두 ${SalvageText.clock(gapUs)})은 무음으로 채워요" +
                    if (estimated) "(구간 크기로 어림한 시각이라 조금 어긋날 수 있어요)" else "",
            )
        }
    }
}
