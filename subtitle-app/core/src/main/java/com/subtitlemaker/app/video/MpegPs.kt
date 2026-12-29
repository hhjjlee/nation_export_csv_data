package com.subtitlemaker.app.video

import java.io.File
import java.io.IOException
import java.util.Locale

/** PS 안의 스트림 하나. [id]는 stream_id(0xC0 등). 비공개 스트림 1의 하위 스트림이면 0xBD80처럼 이어 쓴다. */
data class PsStream(val id: Int, val audio: AudioEs?, val packets: Long) {
    val isVideo: Boolean get() = id in 0xE0..0xEF
    val usable: Boolean get() = audio?.decodable == true
    val label: String
        get() = if (id > 0xFF) String.format(Locale.ROOT, "0x%X/0x%X", id shr 8, id and 0xFF) else String.format(Locale.ROOT, "0x%X", id)
}

data class PsSurvey(val start: Long, val mpeg1: Boolean, val streams: List<PsStream>) {
    /** 꺼낼 소리: 풀 수 있는 형식 가운데 패킷이 가장 많은 것(같으면 번호가 작은 것). */
    fun audio(): PsStream? = streams.filter { it.usable }.maxWithOrNull(compareBy<PsStream> { it.packets }.thenByDescending { it.id })

    /** 화면에 보여 줄 요약. */
    fun describe(): String {
        val parts = mutableListOf("MPEG-PS(${if (mpeg1) "MPEG-1" else "MPEG-2"})")
        if (start > 0) parts += "앞에 다른 데이터 ${start}바이트"
        val listed = streams.filter { it.audio != null || it.isVideo }.take(6).map { s ->
            if (s.audio != null) "소리 스트림 ${s.label}(${s.audio.label}${if (s.audio.decodable) "" else ", 풀 수 없는 형식"})" else "영상 스트림 ${s.label}"
        }
        if (listed.isNotEmpty()) parts += listed.joinToString(", ")
        if (audio() == null) parts += "꺼낼 수 있는 소리 스트림을 찾지 못했어요"
        return parts.joinToString(". ", postfix = ".")
    }
}

/**
 * MPEG-PS(VOB·일부 녹화기·변환기 출력)에서 소리 패킷만 골라 꺼낸다. H.264 영상과 AAC 소리를 담은 PS는 안드로이드 기본
 * 분석기가 0xE0을 MPEG-2 영상, 0xC0을 MP3로 여겨 트랙을 하나도 못 찾고, Media3도 준비를 끝내지 못한다. 소리 데이터는
 * 멀쩡하므로 PES 머리를 떼고 이어 붙이면 된다(AAC는 온전한 ADTS 프레임만 남긴다).
 */
object MpegPs {
    const val DEFAULT_SURVEY_BYTES = 32L shl 20
    private const val START_SEARCH = 64 * 1024
    private const val RESYNC_LIMIT = 16L shl 20
    private const val REPORT_EVERY = 4L shl 20
    private const val MAX_VOTES = 64
    private const val SPAN_WINDOW = 4L shl 20
    private const val PACK = 0xBA
    private const val END = 0xB9
    private const val PRIVATE_1 = 0xBD

    /** PS면 첫 묶음 머리(00 00 01 BA)의 위치, 아니면 null. 첫 64KB 안에서 올바른 묶음 머리 뒤에 다음 패킷이 이어지는 곳을 찾는다. */
    fun find(r: ByteReader): Long? {
        val buf = ByteArray(minOf(r.size, START_SEARCH + 64L).toInt())
        val n = MpegTs.readFully(r, 0, buf, buf.size)
        for (i in 0 until minOf(START_SEARCH, n - 14)) {
            if (!isStart(buf, i, n) || (buf[i + 3].toInt() and 0xFF) != PACK) continue
            val size = packSize(buf, i) ?: continue
            if (isStart(buf, i + size, n) && (buf[i + size + 3].toInt() and 0xFF) >= END) return i.toLong()
        }
        return null
    }

    /** 앞부분([maxBytes]까지)을 훑어 스트림을 정리한다. */
    fun survey(r: ByteReader, start: Long, maxBytes: Long = DEFAULT_SURVEY_BYTES): PsSurvey {
        val stats = LinkedHashMap<Int, Stat>()
        var mpeg1 = false
        walk(r, start, minOf(r.size, start + maxBytes), RESYNC_LIMIT, {}, {}, { mpeg1 = it }, null) { id, b, o, end ->
            val es = audioPayload(id, b, o, end)
            val key = es?.first ?: id
            val s = stats.getOrPut(key) { Stat() }
            s.packets++
            if (es != null && s.votes < MAX_VOTES) (fixedAudio(key) ?: MpegTs.detectAudio(b, es.second, end))?.let { s.vote(it) }
        }
        val streams = stats.filter { (id, s) -> id in 0xE0..0xEF || s.best() != null }.map { (id, s) -> PsStream(id, s.best(), s.packets) }
        return PsSurvey(start, mpeg1, streams.sortedBy { it.id })
    }

    /** [stream]의 소리 데이터를 처음부터 끝까지 [sink]에 모은다. 하나도 못 꺼내면 [IOException]. */
    private fun copyAudio(
        r: ByteReader,
        start: Long,
        stream: PsStream,
        sink: EsCollector,
        onProgress: (Float) -> Unit,
        checkActive: () -> Unit,
    ): ScanStats {
        val span = maxOf(1L, r.size - start)
        val stats = ScanStats()
        walk(r, start, r.size, Long.MAX_VALUE, checkActive, { pos -> onProgress(((pos - start).toFloat() / span).coerceIn(0f, 1f)) }, {}, stats) { id, b, o, end ->
            val es = audioPayload(id, b, o, end) ?: return@walk
            if (es.first != stream.id || es.second >= end) return@walk
            sink.pes(Pes.pts(b, o, end))
            sink.write(b, es.second, end - es.second)
        }
        sink.finish()
        onProgress(1f)
        if (sink.written == 0L) throw IOException("PS에서 소리 데이터를 꺼내지 못했어요(스트림 ${stream.label}).")
        return stats
    }

    /**
     * PS에서 가장 알맞은 소리 스트림을 골라 [dir]에 기본 스트림 조각 파일로 꺼낸다. 0으로 채워진 구간이 길어도 끝까지 읽고,
     * 재생 시각이 빈 곳은 새 조각을 그 시각에 연다. PS가 아니거나 꺼낼 소리가 없으면 그 이유(스트림 구성 설명)를 담은
     * [IOException]. 실패·취소되면 만든 파일을 지운다.
     */
    fun extractAudio(r: ByteReader, dir: File, onProgress: (Float) -> Unit = {}, checkActive: () -> Unit = {}): SalvagedAudio {
        val start = find(r) ?: throw IOException("MPEG-PS 묶음 머리를 찾지 못했어요.")
        val survey = survey(r, start)
        val stream = survey.audio() ?: throw IOException(survey.describe())
        val audio = stream.audio ?: throw IOException(survey.describe())
        val sink = EsCollector(dir, "ps", audio)
        try {
            val stats = copyAudio(r, start, stream, sink, onProgress, checkActive)
            val notes = mutableListOf("MPEG-PS 소리 스트림 ${stream.label}(${audio.label})")
            notes += stats.notes(r, "PS")
            notes += sink.notes()
            return SalvagedAudio(sink.segments(), audio, stream.id, notes)
        } catch (e: Throwable) {
            sink.abort()
            throw e
        }
    }

    /** 처음과 끝 [window]만 읽어 재생 시각(PTS)이 처음부터 끝까지 몇 마이크로초인지. 알 수 없으면 null. */
    fun timeSpanUs(r: ByteReader, start: Long, window: Long = SPAN_WINDOW): Long? {
        val first = HashMap<Int, Long>()
        walk(r, start, minOf(r.size, start + window), window, {}, {}, {}, null) { id, b, o, end ->
            if (id in first || !hasTimeline(id)) return@walk
            Pes.pts(b, o, end)?.let { first[id] = it }
        }
        if (first.isEmpty()) return null
        val tailFrom = maxOf(start, r.size - window)
        val tail = if (tailFrom == start) start else resync(r, tailFrom, r.size, window) ?: return null
        val last = HashMap<Int, Long>()
        walk(r, tail, r.size, window, {}, {}, {}, null) { id, b, o, end ->
            if (id !in first) return@walk
            val p = Pes.pts(b, o, end) ?: return@walk
            last[id] = last[id]?.let { Pes.unwrap(p, it) } ?: p
        }
        return Pes.spanUs(first, last)
    }

    /** 영상·소리(MPEG 오디오·비공개 스트림 1) 패킷. */
    private fun hasTimeline(id: Int) = id in 0xC0..0xEF || id == PRIVATE_1

    // ---- 패킷 ----

    /**
     * [from]부터 패킷을 차례로 읽어 묶음 머리·끝 표시가 아닌 패킷마다 [body](stream_id, 버퍼, 패킷 시작, 패킷 끝)를 부른다.
     * 시작 코드가 깨진 곳에서는 [resyncLimit]바이트 안에서 다음 묶음 머리를 찾아 이어 간다. 건너뛴 곳은 [stats]에 적는다.
     */
    private fun walk(
        r: ByteReader,
        from: Long,
        until: Long,
        resyncLimit: Long,
        checkActive: () -> Unit,
        onPosition: (Long) -> Unit,
        onMpeg1: (Boolean) -> Unit,
        stats: ScanStats?,
        body: (id: Int, b: ByteArray, o: Int, end: Int) -> Unit,
    ) {
        val w = Window(r)
        var pos = from
        var reported = from
        fun skip(at: Long): Boolean {
            val next = resync(r, at + 1, until, resyncLimit) { p -> checkActive(); onPosition(p) }
            if (next == null) {
                stats?.stoppedAt = at
                return false
            }
            stats?.skipped(at, next)
            pos = next
            return true
        }
        while (pos < until) {
            if (pos - reported >= REPORT_EVERY) {
                checkActive()
                onPosition(pos)
                reported = pos
            }
            val o = w.at(pos, 6)
            if (o < 0) break
            val id = w.buf[o + 3].toInt() and 0xFF
            if (!isStart(w.buf, o, o + 6) || id < END) {
                if (!skip(pos)) break
                continue
            }
            when (id) {
                PACK -> {
                    val p = w.at(pos, 14)
                    val size = if (p < 0) null else packSize(w.buf, p)
                    if (size == null) {
                        if (!skip(pos)) break
                        continue
                    }
                    onMpeg1(size == 12)
                    pos += size
                }
                END -> pos += 4
                else -> {
                    val total = 6 + (((w.buf[o + 4].toInt() and 0xFF) shl 8) or (w.buf[o + 5].toInt() and 0xFF))
                    val p = w.at(pos, total)
                    if (p < 0) break
                    body(id, w.buf, p, p + total)
                    pos += total
                }
            }
        }
        checkActive()
    }

    /** 소리 패킷이면 (스트림 번호, 소리 데이터 시작 위치). 비공개 스트림 1은 DVD식 하위 스트림 머리를 뗀다. */
    private fun audioPayload(id: Int, b: ByteArray, o: Int, end: Int): Pair<Int, Int>? {
        if (id !in 0xC0..0xDF && id != PRIVATE_1) return null
        val p = payloadStart(b, o, end)
        if (p < 0 || p >= end) return null
        if (id != PRIVATE_1) return id to p
        val sub = b[p].toInt() and 0xFF
        return when (sub) {
            in 0x80..0x8F -> ((PRIVATE_1 shl 8) or sub) to p + 4
            in 0xA0..0xA7 -> ((PRIVATE_1 shl 8) or sub) to p + 7
            else -> id to p
        }
    }

    /** 하위 스트림 번호만으로 정해지는 형식(DVD 규칙). */
    private fun fixedAudio(key: Int): AudioEs? = when (key and 0xFF) {
        in 0x88..0x8F -> if (key shr 8 == PRIVATE_1) AudioEs.DTS else null
        in 0xA0..0xA7 -> if (key shr 8 == PRIVATE_1) AudioEs.LPCM else null
        else -> null
    }

    /** PES 머리(MPEG-2 또는 MPEG-1) 뒤 내용의 시작. 머리가 이상하면 -1. */
    private fun payloadStart(b: ByteArray, o: Int, end: Int): Int {
        var i = o + 6
        if (i >= end) return -1
        if ((b[i].toInt() and 0xC0) == 0x80) {
            if (i + 3 > end) return -1
            val p = i + 3 + (b[i + 2].toInt() and 0xFF)
            return if (p <= end) p else -1
        }
        var stuffing = 0
        while (i < end && b[i] == 0xFF.toByte() && stuffing < 16) {
            i++
            stuffing++
        }
        if (i < end && (b[i].toInt() and 0xC0) == 0x40) i += 2
        if (i >= end) return -1
        i += when {
            (b[i].toInt() and 0xF0) == 0x20 -> 5
            (b[i].toInt() and 0xF0) == 0x30 -> 10
            (b[i].toInt() and 0xFF) == 0x0F -> 1
            else -> return -1
        }
        return if (i <= end) i else -1
    }

    /** 묶음 머리 길이: MPEG-2는 14바이트+채움, MPEG-1은 12바이트. 어느 쪽도 아니면 null. */
    private fun packSize(b: ByteArray, i: Int): Int? {
        val b4 = b[i + 4].toInt() and 0xFF
        return when {
            b4 shr 6 == 1 -> 14 + (b[i + 13].toInt() and 7)
            b4 shr 4 == 2 -> 12
            else -> null
        }
    }

    /** [i]에 시작 코드(00 00 01)와 번호 바이트가 [end] 안에 있다. */
    private fun isStart(b: ByteArray, i: Int, end: Int) = i + 3 < end && b[i].toInt() == 0 && b[i + 1].toInt() == 0 && b[i + 2].toInt() == 1

    /** [from]부터 [limit]바이트 안에서 다음 올바른 묶음 머리를 찾는다. 오래 걸릴 수 있어 4MB마다 [onScan](위치)을 부른다. */
    private fun resync(r: ByteReader, from: Long, until: Long, limit: Long, onScan: (Long) -> Unit = {}): Long? {
        val buf = ByteArray(64 * 1024)
        var p = from
        val stop = if (limit >= until - from) until else from + limit
        var rounds = 0
        while (p < stop) {
            if (++rounds % 64 == 0) onScan(p)
            val n = MpegTs.readFully(r, p, buf, minOf(buf.size.toLong(), r.size - p).toInt())
            if (n < 14) return null
            for (i in 0..n - 14) {
                if (isStart(buf, i, n) && (buf[i + 3].toInt() and 0xFF) == PACK && packSize(buf, i) != null) return p + i
            }
            p += n - 13
        }
        return null
    }

    /** 파일의 한 구간을 메모리에 올려 두고 패킷을 읽는다(패킷은 최대 64KB). */
    private class Window(private val r: ByteReader) {
        val buf = ByteArray(1 shl 20)
        private var start = 0L
        private var len = 0

        /** [pos]부터 [n]바이트를 올려 버퍼 안의 위치를 돌려준다. 파일 끝이라 모자라면 -1. */
        fun at(pos: Long, n: Int): Int {
            if (pos >= start && pos + n <= start + len) return (pos - start).toInt()
            start = pos
            len = MpegTs.readFully(r, pos, buf, buf.size)
            return if (n <= len) 0 else -1
        }
    }

    private class Stat {
        var packets = 0L
        private val counts = IntArray(AudioEs.entries.size)
        val votes: Int get() = counts.sum()
        fun vote(a: AudioEs) { counts[a.ordinal]++ }
        fun best(): AudioEs? = counts.indices.filter { counts[it] > 0 }.maxByOrNull { counts[it] }?.let { AudioEs.entries[it] }
    }
}
