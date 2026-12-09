package com.subtitlemaker.app.video

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale

/** 소리 기본 스트림(ES) 종류. [ext]는 꺼낸 소리를 담을 임시 파일의 확장자(분석기가 확장자로 형식을 고른다). */
enum class AudioEs(val label: String, val ext: String, val decodable: Boolean) {
    AAC("AAC", "aac", true),
    MPEG("MP3/MP2", "mp3", true),
    AC3("AC3", "ac3", true),
    EAC3("E-AC3", "ec3", true),
    DTS("DTS", "dts", false),
    LPCM("LPCM", "pcm", false),
}

/** TS·PS에서 꺼내 [file]에 담은 소리 스트림([stream]: TS는 PID, PS는 stream_id). 다 쓰면 지운다. */
class SalvagedAudio(val file: File, val audio: AudioEs, val stream: Int)

/** TS 패킷 크기(188, 또는 앞에 4바이트가 붙는 192)와 첫 동기 바이트(0x47)의 위치. */
data class TsLayout(val packetSize: Int, val firstSync: Long)

/** TS 안의 스트림 하나(PID). 목차(PMT)가 있으면 [streamType], PES 머리에서 읽었으면 [streamId]가 있다. */
data class TsStream(
    val pid: Int,
    val streamType: Int?,
    val streamId: Int?,
    val audio: AudioEs?,
    val packets: Long,
    val scrambled: Long,
) {
    val isVideo: Boolean get() = (streamId != null && streamId in 0xE0..0xEF) || streamType in VIDEO_TYPES

    /** 풀 수 있는 소리이고, 대부분이 암호화되어 있지 않다. */
    val usable: Boolean get() = audio?.decodable == true && scrambled * 2 < packets

    private companion object {
        val VIDEO_TYPES = setOf(0x01, 0x02, 0x10, 0x1B, 0x24, 0x33, 0x42, 0xEA)
    }
}

data class TsSurvey(val layout: TsLayout, val packets: Long, val hasPat: Boolean, val hasPmt: Boolean, val streams: List<TsStream>) {
    /** 꺼낼 소리: 풀 수 있는 형식 가운데 패킷이 가장 많은 것(같으면 PID가 작은 것). */
    fun audio(): TsStream? = streams.filter { it.usable }.maxWithOrNull(compareBy<TsStream> { it.packets }.thenByDescending { it.pid })

    /** 화면에 보여 줄 요약. */
    fun describe(): String {
        val parts = mutableListOf("MPEG-TS(${layout.packetSize}바이트 패킷)")
        parts += when {
            hasPat && hasPmt -> "목차(PAT/PMT) 있음"
            hasPat -> "목차 중 PAT만 있고 PMT가 없음"
            else -> "목차(PAT/PMT) 없음"
        }
        val listed = streams.filter { it.audio != null || it.isVideo }.take(6).map { s ->
            val pid = String.format(Locale.ROOT, "0x%X", s.pid)
            when {
                s.audio != null -> "소리 PID $pid(${s.audio.label}${if (s.audio.decodable) "" else ", 풀 수 없는 형식"})"
                else -> "영상 PID $pid"
            }
        }
        if (listed.isNotEmpty()) parts += listed.joinToString(", ")
        val scrambled = streams.sumOf { it.scrambled }
        val total = streams.sumOf { it.packets }
        if (scrambled > 0 && total > 0) parts += "암호화된 패킷 ${maxOf(1L, scrambled * 100 / total)}%(암호화된 부분은 풀 수 없어요)"
        if (audio() == null) parts += "꺼낼 수 있는 소리 스트림을 찾지 못했어요"
        return parts.joinToString(". ", postfix = ".")
    }
}

/**
 * MPEG-TS에서 소리를 직접 꺼낸다. 목차(PAT/PMT)가 빠졌거나 앞에 쓰레기가 붙은 TS는 안드로이드 기본 분석기가
 * 트랙을 못 찾고 Media3도 준비를 끝내지 못하지만, 소리 패킷 자체는 멀쩡한 경우가 많다. PES 머리의 stream_id와
 * 소리 프레임의 동기 신호로 소리 스트림을 찾아 그대로 이어 붙인다(AAC는 온전한 ADTS 프레임만 남긴다).
 */
object MpegTs {
    const val DEFAULT_SURVEY_BYTES = 32L shl 20
    private const val TS = 188
    private const val SYNC = 0x47.toByte()
    private const val CHUNK_PACKETS = 4096
    private const val LAYOUT_SEARCH = 64 * 1024
    private const val RESYNC_LIMIT = 16L shl 20
    private const val MAX_VOTES = 64

    /** TS면 패킷 배치, 아니면 null. 첫 64KB 안에서 동기 바이트가 패킷 간격으로 5번 이어지는 곳을 찾는다. */
    fun layout(r: ByteReader): TsLayout? {
        val buf = ByteArray(minOf(r.size, LAYOUT_SEARCH + 192L * 5).toInt())
        val n = readFully(r, 0, buf, buf.size)
        for (ps in intArrayOf(TS, 192)) {
            for (off in 0 until minOf(LAYOUT_SEARCH, n)) {
                if (off + ps * 4 + 1 > n) break
                if ((0 until 5).all { k -> buf[off + k * ps] == SYNC }) return TsLayout(ps, off.toLong())
            }
        }
        return null
    }

    /**
     * TS에서 가장 알맞은 소리 스트림을 골라 [dir]에 기본 스트림 파일(.aac·.mp3·.ac3·.ec3)로 꺼낸다.
     * TS가 아니거나 꺼낼 소리가 없으면 그 이유(스트림 구성 설명)를 담은 [IOException]. 실패·취소되면 만든 파일을 지운다.
     */
    fun extractAudioFile(r: ByteReader, dir: File, onProgress: (Float) -> Unit = {}, checkActive: () -> Unit = {}): SalvagedAudio {
        val layout = layout(r) ?: throw IOException("MPEG-TS 패킷을 찾지 못했어요.")
        val survey = survey(r, layout)
        val stream = survey.audio() ?: throw IOException(survey.describe())
        val audio = stream.audio ?: throw IOException(survey.describe())
        val file = writeEs(dir, "ts", audio) { copyAudio(r, layout, stream, it, onProgress, checkActive) }
        return SalvagedAudio(file, audio, stream.pid)
    }

    /** [dir]에 소리 파일을 만들어 [copy]로 채운다. 실패·취소되면 지운다. */
    internal fun writeEs(dir: File, prefix: String, audio: AudioEs, copy: (OutputStream) -> Unit): File {
        val file = File(dir, "$prefix-audio-${System.nanoTime()}.${audio.ext}")
        try {
            file.outputStream().buffered(1 shl 20).use(copy)
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
        return file
    }

    /** 앞부분([maxBytes]까지)을 훑어 목차와 스트림을 정리한다. */
    fun survey(r: ByteReader, layout: TsLayout, maxBytes: Long = DEFAULT_SURVEY_BYTES): TsSurvey {
        var packets = 0L
        var hasPat = false
        var hasPmt = false
        val pmtPids = HashSet<Int>()
        val types = HashMap<Int, Int>()
        val stats = HashMap<Int, PidStat>()
        forEachPacket(r, layout, layout.firstSync, minOf(r.size, layout.firstSync + maxBytes), {}, {}) { b, o ->
            packets++
            val h = Header.of(b, o) ?: return@forEachPacket
            when {
                h.pid == 0x1FFF -> {}
                h.pid == 0 -> if (h.pusi && h.hasPayload) parsePat(b, h.payload, o + TS)?.let { hasPat = true; pmtPids += it }
                h.pid in pmtPids -> if (h.pusi && h.hasPayload) parsePmt(b, h.payload, o + TS)?.let { hasPmt = true; types += it }
                else -> {
                    val s = stats.getOrPut(h.pid) { PidStat() }
                    s.packets++
                    if (h.scrambled) {
                        s.scrambled++
                    } else if (h.pusi && h.hasPayload) {
                        readPesStart(b, h.payload, o + TS)?.let { (sid, esStart) ->
                            s.streamId = sid
                            if (isAudioStreamId(sid) && s.votes < MAX_VOTES) detectAudio(b, esStart, o + TS)?.let { s.vote(it) }
                        }
                    }
                }
            }
        }
        val streams = stats.filter { (pid, s) -> s.streamId != null || types[pid] != null || s.scrambled > 0 }.map { (pid, s) ->
            TsStream(pid, types[pid], s.streamId, s.best() ?: audioFromType(types[pid]), s.packets, s.scrambled)
        }.sortedBy { it.pid }
        return TsSurvey(layout, packets, hasPat, hasPmt, streams)
    }

    /**
     * [stream]의 소리 데이터를 처음부터 끝까지 [out]에 쓴다. 쓴 바이트 수를 돌려준다. 소리를 하나도 못 꺼내면 [IOException].
     * [checkActive]는 덩어리마다 불러 취소를 확인한다(던지면 그대로 올려 보낸다).
     */
    fun copyAudio(
        r: ByteReader,
        layout: TsLayout,
        stream: TsStream,
        out: OutputStream,
        onProgress: (Float) -> Unit = {},
        checkActive: () -> Unit = {},
    ): Long {
        val sink: EsSink = if (stream.audio == AudioEs.AAC) AdtsSanitizer(out) else PassThrough(out)
        val pes = PesAssembler(sink)
        val start = layout.firstSync
        val span = maxOf(1L, r.size - start)
        forEachPacket(r, layout, start, r.size, checkActive, { pos -> onProgress(((pos - start).toFloat() / span).coerceIn(0f, 1f)) }) { b, o ->
            val h = Header.of(b, o) ?: return@forEachPacket
            if (h.pid != stream.pid || h.scrambled) return@forEachPacket
            if (h.pusi) pes.start()
            if (h.hasPayload) pes.feed(b, h.payload, o + TS)
        }
        sink.finish()
        onProgress(1f)
        if (sink.written == 0L) throw IOException(String.format(Locale.ROOT, "TS에서 소리 데이터를 꺼내지 못했어요(PID 0x%X).", stream.pid))
        return sink.written
    }

    // ---- 패킷 ----

    private class Header(val pid: Int, val pusi: Boolean, val scrambled: Boolean, val payload: Int, val hasPayload: Boolean) {
        companion object {
            /** 전송 오류 표시가 있거나 적응 필드가 패킷을 넘치면 null. [payload]는 내용 시작 위치. */
            fun of(b: ByteArray, o: Int): Header? {
                val b1 = b[o + 1].toInt() and 0xFF
                if (b1 and 0x80 != 0) return null
                val b3 = b[o + 3].toInt() and 0xFF
                val afc = (b3 shr 4) and 3
                var payload = o + 4
                if (afc == 2 || afc == 3) payload += 1 + (b[o + 4].toInt() and 0xFF)
                if (payload > o + TS) return null
                val pid = ((b1 and 0x1F) shl 8) or (b[o + 2].toInt() and 0xFF)
                return Header(pid, b1 and 0x40 != 0, (b3 shr 6) != 0, payload, (afc == 1 || afc == 3) && payload < o + TS)
            }
        }
    }

    /**
     * [from]~[until] 사이의 패킷마다 [onPacket](버퍼, 동기 바이트 위치)을 부른다. 동기가 깨지면(쓰레기·잘린 패킷)
     * 동기 바이트가 패킷 간격으로 다시 이어지는 곳을 찾아 계속한다. 덩어리마다 [onChunk](파일 위치)를 부른다.
     */
    private fun forEachPacket(
        r: ByteReader,
        layout: TsLayout,
        from: Long,
        until: Long,
        checkActive: () -> Unit,
        onChunk: (Long) -> Unit,
        onPacket: (ByteArray, Int) -> Unit,
    ) {
        val ps = layout.packetSize
        val buf = ByteArray(ps * CHUNK_PACKETS)
        var pos = from
        while (pos + TS <= until) {
            checkActive()
            onChunk(pos)
            val n = readFully(r, pos, buf, minOf(buf.size.toLong(), until - pos).toInt())
            if (n < TS) break
            var i = 0
            var lost = false
            while (i + TS <= n) {
                if (buf[i] != SYNC) {
                    lost = true
                    break
                }
                onPacket(buf, i)
                i += ps
            }
            pos = if (lost) resync(r, pos + i + 1, ps, until) ?: break else if (i == 0) break else pos + i
        }
    }

    /** [start] 뒤에서 동기 바이트가 패킷 간격으로 (파일 안에서 가능한 만큼, 최대 3번) 이어지는 첫 위치. */
    private fun resync(r: ByteReader, start: Long, ps: Int, until: Long): Long? {
        val window = ByteArray(64 * 1024 + 2 * ps + 1)
        var base = start
        while (base < until && base - start < RESYNC_LIMIT) {
            val n = readFully(r, base, window, minOf(window.size.toLong(), r.size - base).toInt())
            if (n <= 0) return null
            val last = if (n == window.size) n - 2 * ps - 1 else n
            for (i in 0 until last) {
                if (window[i] != SYNC) continue
                val ok = (1..2).all { k -> val j = i + k * ps; j >= n || window[j] == SYNC }
                if (ok) return base + i
            }
            if (n < window.size) return null
            base += last
        }
        return null
    }

    // ---- 목차 ----

    private fun parsePat(b: ByteArray, p: Int, end: Int): Set<Int>? {
        val s = p + 1 + (b[p].toInt() and 0xFF)
        if (s + 8 > end || b[s].toInt() != 0x00) return null
        val sectionEnd = minOf(s + 3 + sectionLength(b, s) - 4, end)
        val pids = HashSet<Int>()
        var e = s + 8
        while (e + 4 <= sectionEnd) {
            val program = ((b[e].toInt() and 0xFF) shl 8) or (b[e + 1].toInt() and 0xFF)
            if (program != 0) pids += ((b[e + 2].toInt() and 0x1F) shl 8) or (b[e + 3].toInt() and 0xFF)
            e += 4
        }
        return pids
    }

    private fun parsePmt(b: ByteArray, p: Int, end: Int): Map<Int, Int>? {
        val s = p + 1 + (b[p].toInt() and 0xFF)
        if (s + 12 > end || b[s].toInt() != 0x02) return null
        val sectionEnd = minOf(s + 3 + sectionLength(b, s) - 4, end)
        val types = HashMap<Int, Int>()
        var i = s + 12 + (((b[s + 10].toInt() and 0x0F) shl 8) or (b[s + 11].toInt() and 0xFF))
        while (i + 5 <= sectionEnd) {
            types[((b[i + 1].toInt() and 0x1F) shl 8) or (b[i + 2].toInt() and 0xFF)] = b[i].toInt() and 0xFF
            i += 5 + (((b[i + 3].toInt() and 0x0F) shl 8) or (b[i + 4].toInt() and 0xFF))
        }
        return types
    }

    private fun sectionLength(b: ByteArray, s: Int) = ((b[s + 1].toInt() and 0x0F) shl 8) or (b[s + 2].toInt() and 0xFF)

    private fun audioFromType(type: Int?): AudioEs? = when (type) {
        0x0F -> AudioEs.AAC
        0x03, 0x04 -> AudioEs.MPEG
        0x81 -> AudioEs.AC3
        0x87 -> AudioEs.EAC3
        0x82, 0x85, 0x86, 0x8A -> AudioEs.DTS
        else -> null
    }

    // ---- PES와 소리 형식 ----

    /** MPEG 오디오(0xC0~0xDF), 비공개 스트림 1(0xBD: AC3·DTS 등), 확장 스트림(0xFD). */
    private fun isAudioStreamId(sid: Int) = sid in 0xC0..0xDF || sid == 0xBD || sid == 0xFD

    /** 패킷 안에서 PES 머리가 끝나면 (stream_id, 소리 데이터 시작 위치). */
    private fun readPesStart(b: ByteArray, p: Int, end: Int): Pair<Int, Int>? {
        if (p + 9 > end || b[p].toInt() != 0 || b[p + 1].toInt() != 0 || b[p + 2].toInt() != 1) return null
        val esStart = p + 9 + (b[p + 8].toInt() and 0xFF)
        return if (esStart <= end) (b[p + 3].toInt() and 0xFF) to esStart else null
    }

    /** [from]에서 시작하는 소리 프레임의 형식. 프레임이 PES 시작에 맞춰 있지 않으면 앞 64바이트 안에서 찾는다. */
    internal fun detectAudio(b: ByteArray, from: Int, end: Int): AudioEs? {
        for (i in from until minOf(end - 5, from + 64)) {
            frameAt(b, i)?.let { return it }
        }
        return null
    }

    private fun frameAt(b: ByteArray, i: Int): AudioEs? {
        val b0 = b[i].toInt() and 0xFF
        val b1 = b[i + 1].toInt() and 0xFF
        val b2 = b[i + 2].toInt() and 0xFF
        if (b0 == 0xFF && (b1 and 0xF6) == 0xF0) {
            val fl = ((b[i + 3].toInt() and 3) shl 11) or ((b[i + 4].toInt() and 0xFF) shl 3) or ((b[i + 5].toInt() and 0xFF) shr 5)
            return if (((b2 shr 2) and 0xF) <= 12 && fl >= 7) AudioEs.AAC else null
        }
        if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
            val version = (b1 shr 3) and 3
            val layer = (b1 shr 1) and 3
            val bitrate = b2 shr 4
            val rate = (b2 shr 2) and 3
            return if (version != 1 && layer != 0 && bitrate in 1..14 && rate != 3) AudioEs.MPEG else null
        }
        if (b0 == 0x0B && b1 == 0x77) {
            val bsid = ((b[i + 5].toInt() and 0xFF) shr 3) and 0x1F
            val b4 = b[i + 4].toInt() and 0xFF
            return when {
                bsid <= 10 && (b4 shr 6) != 3 && (b4 and 0x3F) < 38 -> AudioEs.AC3
                bsid in 11..16 -> AudioEs.EAC3
                else -> null
            }
        }
        if (b0 == 0x7F && b1 == 0xFE && b2 == 0x80 && (b[i + 3].toInt() and 0xFF) == 0x01) return AudioEs.DTS
        return null
    }

    private class PidStat {
        var packets = 0L
        var scrambled = 0L
        var streamId: Int? = null
        private val counts = IntArray(AudioEs.entries.size)
        val votes: Int get() = counts.sum()
        fun vote(a: AudioEs) { counts[a.ordinal]++ }
        fun best(): AudioEs? = counts.indices.filter { counts[it] > 0 }.maxByOrNull { counts[it] }?.let { AudioEs.entries[it] }
    }

    /** TS 패킷에 흩어진 PES를 이어 붙여, 머리를 떼고 소리 데이터만 [sink]로 보낸다. 머리가 패킷 사이에 갈려도 된다. */
    private class PesAssembler(private val sink: EsSink) {
        private val header = ByteArray(9 + 255)
        private var headerLen = 0
        private var need = 9
        private var state = WAITING

        fun start() {
            state = HEADER
            headerLen = 0
            need = 9
        }

        fun feed(b: ByteArray, from: Int, to: Int) {
            var i = from
            while (state == HEADER && i < to) {
                header[headerLen++] = b[i++]
                if (headerLen == 9) {
                    if (header[0].toInt() != 0 || header[1].toInt() != 0 || header[2].toInt() != 1) {
                        state = WAITING
                        return
                    }
                    need = 9 + (header[8].toInt() and 0xFF)
                }
                if (headerLen >= 9 && headerLen == need) state = PAYLOAD
            }
            if (state == PAYLOAD && i < to) sink.write(b, i, to - i)
        }

        private companion object {
            const val WAITING = 0
            const val HEADER = 1
            const val PAYLOAD = 2
        }
    }

    internal interface EsSink {
        val written: Long
        fun write(b: ByteArray, off: Int, len: Int)
        fun finish()
    }

    internal class PassThrough(private val out: OutputStream) : EsSink {
        override var written = 0L
        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            written += len
        }
        override fun finish() = out.flush()
    }

    /**
     * ADTS(AAC) 프레임 경계를 따라가며 온전한 프레임만 내보낸다. 다음 프레임의 동기 신호가 제자리에 있는지 확인하므로,
     * 패킷 손실로 깨진 프레임은 버리고 다음 동기 신호에서 다시 잡는다. 안드로이드 기본 AAC 분석기는 깨진 프레임에서
     * 읽기를 멈추기 때문에 꼭 필요하다.
     */
    internal class AdtsSanitizer(private val out: OutputStream) : EsSink {
        private var buf = ByteArray(1 shl 16)
        private var len = 0
        override var written = 0L

        override fun write(b: ByteArray, off: Int, len: Int) {
            if (this.len + len > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, this.len + len))
            System.arraycopy(b, off, buf, this.len, len)
            this.len += len
            drain(final = false)
        }

        override fun finish() {
            drain(final = true)
            out.flush()
        }

        private fun isSync(i: Int) = buf[i] == 0xFF.toByte() && (buf[i + 1].toInt() and 0xF6) == 0xF0

        private fun drain(final: Boolean) {
            var i = 0
            while (true) {
                while (i + 1 < len && !isSync(i)) i++
                if (i + 7 > len) break
                val fl = ((buf[i + 3].toInt() and 3) shl 11) or ((buf[i + 4].toInt() and 0xFF) shl 3) or ((buf[i + 5].toInt() and 0xFF) shr 5)
                if (fl < 7 || ((buf[i + 2].toInt() shr 2) and 0xF) > 12) {
                    i++
                    continue
                }
                if (i + fl > len) break
                if (i + fl + 1 < len) {
                    if (!isSync(i + fl)) {
                        i++
                        continue
                    }
                } else if (!final) {
                    break
                }
                out.write(buf, i, fl)
                written += fl
                i += fl
            }
            if (final) {
                len = 0
                return
            }
            System.arraycopy(buf, i, buf, 0, len - i)
            len -= i
        }
    }

    internal fun readFully(r: ByteReader, pos: Long, buf: ByteArray, len: Int): Int {
        var total = 0
        while (total < len) {
            val n = r.readAt(pos + total, buf, total, len - total)
            if (n <= 0) break
            total += n
        }
        return total
    }
}
