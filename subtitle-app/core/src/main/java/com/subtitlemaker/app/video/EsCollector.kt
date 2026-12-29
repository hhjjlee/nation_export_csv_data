package com.subtitlemaker.app.video

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale

/**
 * TS·PS·AVI에서 꺼낸 소리 조각 파일 하나([audio] 형식). [startUs]는 첫 조각의 첫 소리를 0으로 둔 재생 시각(마이크로초,
 * AVI는 영상 시작을 0으로 둔 시각)이고, null이면 시각을 믿을 수 없어(녹화를 이어 붙여 시각이 처음으로 돌아감, 소리 설정이
 * 바뀜, 영상 없는 AVI의 깨진 구간) 앞 조각 바로 뒤에 잇는다.
 */
class EsSegment(val file: File, val startUs: Long?, val audio: AudioEs)

/**
 * 소리 기본 스트림(PES 내용)을 조각 파일로 모은다.
 * - 재생 시각(PTS)이 1초 넘게 건너뛰면(다운로드가 덜 돼 0으로 채워진 구간, 끊긴 녹화) 새 조각을 그 시각에 연다.
 *   디코드할 때 빈 구간을 무음으로 채워, 그 뒤 자막이 앞당겨지지 않게 한다.
 * - 시각이 0.1초 넘게 뒤로 가거나 6시간 넘게 뛰면(이어 붙인 녹화) 새 조각을 앞 조각 바로 뒤에 잇고, 그 뒤 시각은 이어진 것으로 본다.
 * - AAC는 온전한 프레임만 남기고([AdtsFramer]), 샘플레이트·채널 설정이 바뀌면 새 조각을 연다. 안드로이드 기본 분석기는
 *   첫 프레임의 설정으로 끝까지 읽고 깨진 프레임에서 읽기를 멈추기 때문이다.
 */
internal class EsCollector(private val dir: File, private val prefix: String, private var audio: AudioEs) {
    private val done = mutableListOf<EsSegment>()
    private var out: OutputStream? = null
    private var file: File? = null
    private var nextStart: Long? = 0L
    private var base: Long? = null
    private var last: Long? = null
    private var setting = -1
    private var framer = framerFor(audio)
    private var switched = false

    var written = 0L
        private set

    /** 재생 시각이 비어 새 조각을 그 시각에 연 횟수. */
    var gaps = 0
        private set

    /** 재생 시각이 처음으로 돌아가(또는 터무니없이 뛰어) 앞 조각 뒤에 이어 붙인 횟수. */
    var resets = 0
        private set

    /** AAC 설정(샘플레이트·채널)이 바뀐 횟수. */
    var settingChanges = 0
        private set

    /** 다른 소리 스트림으로 옮겨 간 횟수([switchTo]). */
    var switches = 0
        private set

    /** 빈 구간을 모두 더한 길이(마이크로초). */
    var gapUs = 0L
        private set

    /** 첫 소리부터 마지막 PES 시각까지(마이크로초). 시각이 하나도 없으면 null. */
    val endUs: Long? get() = last?.let { l -> base?.let { Pes.toUs(l - it) } }

    /** 새 PES가 시작된다. [pts]는 그 PES 머리의 33비트 재생 시각(없으면 null). */
    fun pes(pts: Long?) {
        if (pts == null) return
        val prev = last
        val now = if (prev == null) pts else Pes.unwrap(pts, prev)
        last = now
        val b = base
        if (b == null || prev == null) {
            base = now
            switched = false
            return
        }
        val delta = now - prev
        if (switched) {
            switched = false
            // 다른 스트림의 시각이 앞 소리에 바로 이어지지 않으면 따로 시작한 녹화다: 앞 소리 바로 뒤에 잇는다.
            if (delta < -BACK || delta > SAME_CLOCK) {
                resets++
                base = now - (prev - b)
                return
            }
        }
        if (delta >= -BACK && delta <= GAP) return
        framer?.flush()
        close()
        if (delta > GAP && delta <= MAX_GAP) {
            gaps++
            gapUs += Pes.toUs(delta)
            nextStart = Pes.toUs(now - b)
        } else {
            resets++
            // 새 시각이 앞 시각에 이어진 것으로 본다: 그래야 그 뒤의 빈 구간도 제자리에 놓인다.
            base = now - (prev - b)
            nextStart = null
        }
    }

    fun write(b: ByteArray, off: Int, len: Int) {
        if (len <= 0) return
        val f = framer
        if (f != null) f.write(b, off, len) else emit(b, off, len)
    }

    /**
     * 다른 소리 스트림(이어 붙인 파일에서 PID나 형식이 바뀐 곳)으로 옮겨 간다. 지금 조각을 닫고 [audio] 형식의 새 조각을
     * 연다. 새 스트림의 첫 시각이 앞 소리에 10초 안쪽으로 이어지면 같은 시계로 보고, 아니면 앞 소리 바로 뒤에 잇는다.
     */
    fun switchTo(audio: AudioEs) {
        framer?.flush()
        close()
        this.audio = audio
        framer = framerFor(audio)
        setting = -1
        switched = true
        switches++
    }

    /**
     * 재생 시각이 없는 파일(AVI)에서 깨진 구간을 만났다: 지금 조각을 닫는다. 다음 조각은 시작 시각 없이(null) 열리고,
     * 제자리는 꺼내는 쪽이 따로 정한다. 열린 조각이 없으면 아무것도 하지 않는다.
     */
    fun cut() {
        framer?.flush()
        close()
    }

    private fun framerFor(a: AudioEs) = if (a == AudioEs.AAC) AdtsFramer(::frame) else null

    fun finish() {
        framer?.flush()
        close()
    }

    fun segments(): List<EsSegment> = done.toList()

    /** 진단용 설명: 소리가 덮는 재생 시각, 빈 구간, 이어 붙인 곳, 설정이 바뀐 곳. */
    fun notes(): List<String> {
        val notes = mutableListOf<String>()
        endUs?.let { notes += "소리 재생 시각: 처음부터 ${SalvageText.clock(it)}까지" }
        if (gaps > 0) notes += "재생 시각이 빈 구간 ${gaps}곳(모두 ${SalvageText.clock(gapUs)})은 무음으로 채워요"
        if (resets > 0) notes += "재생 시각이 처음으로 돌아간 곳 ${resets}곳은 앞 소리 바로 뒤에 이어 붙여요"
        if (settingChanges > 0) notes += "소리 설정(샘플레이트·채널)이 바뀐 곳 ${settingChanges}곳에서 나눠 풀어요"
        return notes
    }

    /** 실패·취소: 만든 파일을 모두 지운다. */
    fun abort() {
        try {
            out?.close()
        } catch (_: IOException) {
        }
        file?.delete()
        out = null
        file = null
        done.forEach { it.file.delete() }
        done.clear()
    }

    private fun frame(b: ByteArray, off: Int, len: Int) {
        val key = ((b[off + 2].toInt() and 0xFD) shl 8) or (b[off + 3].toInt() and 0xC0)
        if (setting != -1 && key != setting && out != null) {
            settingChanges++
            close()
            nextStart = null
        }
        setting = key
        emit(b, off, len)
    }

    private fun emit(b: ByteArray, off: Int, len: Int) {
        val o = out ?: open()
        o.write(b, off, len)
        written += len
    }

    private fun open(): OutputStream {
        val f = File(dir, "$prefix-audio-${System.nanoTime()}-${done.size}.${audio.ext}")
        file = f
        return f.outputStream().buffered(1 shl 20).also { out = it }
    }

    /** 지금 조각을 닫는다. 아무것도 안 쓴 조각은 만들지 않는다. 다음 조각은 따로 정하지 않으면 바로 뒤에 잇는다. */
    private fun close() {
        val o = out ?: return
        o.close()
        done += EsSegment(file!!, nextStart, audio)
        out = null
        file = null
        nextStart = null
    }

    private companion object {
        /** 1초. 소리 PES 하나는 보통 1초보다 훨씬 짧다. 이보다 많이 앞으로 뛰면 빈 구간이다. */
        const val GAP = Pes.CLOCK

        /** 0.1초. 소리 시각은 뒤로 가지 않으므로, 반올림 오차보다 크게 뒤로 가면 시각이 새로 시작된 것이다. */
        const val BACK = Pes.CLOCK / 10

        /** 10초. 다른 스트림으로 옮겨 갈 때 이 안쪽으로 이어지면 같은 시계로 본다. */
        const val SAME_CLOCK = 10 * Pes.CLOCK

        /** 6시간. 이보다 큰 건너뜀은 빈 구간이 아니라 시각이 새로 시작된 것으로 본다. */
        const val MAX_GAP = 6 * 3600 * Pes.CLOCK
    }
}

/**
 * ADTS(AAC) 프레임 경계를 따라가며 온전한 프레임만 [emit]으로 내보낸다. 다음 프레임의 동기 신호가 제자리에 있는지
 * 확인하므로, 패킷 손실로 깨진 프레임은 버리고 다음 동기 신호에서 다시 잡는다.
 */
internal class AdtsFramer(private val emit: (ByteArray, Int, Int) -> Unit) {
    private var buf = ByteArray(1 shl 16)
    private var len = 0

    fun write(b: ByteArray, off: Int, len: Int) {
        if (this.len + len > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, this.len + len))
        System.arraycopy(b, off, buf, this.len, len)
        this.len += len
        drain(final = false)
    }

    /** 남은 온전한 프레임을 내보내고, 끝이 잘린 프레임은 버린다(끝, 또는 재생 시각이 끊긴 곳). */
    fun flush() = drain(final = true)

    private fun isSync(i: Int) = buf[i] == 0xFF.toByte() && (buf[i + 1].toInt() and 0xF6) == 0xF0

    private fun drain(final: Boolean) {
        var i = 0
        while (true) {
            while (i + 1 < len && !isSync(i)) i++
            if (i + 7 > len) break
            val fl = ((buf[i + 3].toInt() and 3) shl 11) or ((buf[i + 4].toInt() and 0xFF) shl 3) or ((buf[i + 5].toInt() and 0xFF) shr 5)
            val headerSize = if (buf[i + 1].toInt() and 1 == 1) 7 else 9
            if (fl < headerSize || ((buf[i + 2].toInt() shr 2) and 0xF) > 12) {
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
            emit(buf, i, fl)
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

/** 진단 문구에 쓰는 크기·시각 표기. */
internal object SalvageText {
    fun bytes(n: Long): String = when {
        n >= 1L shl 30 -> String.format(Locale.ROOT, "%.1f GB", n / (1L shl 30).toDouble())
        n >= 1L shl 20 -> String.format(Locale.ROOT, "%.1f MB", n / (1L shl 20).toDouble())
        n >= 1024 -> "${n / 1024} KB"
        else -> "${n}바이트"
    }

    fun clock(us: Long): String {
        val s = us / 1_000_000
        return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    }

    /** [from]부터 파일 끝까지 몇 군데(처음·가운데·끝 64KB)를 읽어 모두 0인지. */
    fun allZero(r: ByteReader, from: Long): Boolean {
        val buf = ByteArray(64 * 1024)
        val rest = r.size - from
        if (rest <= 0) return false
        for (at in longArrayOf(from, from + rest / 2, maxOf(from, r.size - buf.size))) {
            val n = MpegTs.readFully(r, at, buf, minOf(buf.size.toLong(), r.size - at).toInt())
            for (i in 0 until n) if (buf[i].toInt() != 0) return false
        }
        return true
    }
}
