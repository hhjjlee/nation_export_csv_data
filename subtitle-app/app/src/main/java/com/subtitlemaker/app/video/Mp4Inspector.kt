package com.subtitlemaker.app.video

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Locale

/** 임의 위치에서 읽을 수 있는 바이트(파일·원본 파일 설명자·테스트용 배열). */
interface ByteReader {
    val size: Long

    /** [position]부터 최대 [len]바이트를 읽어 읽은 수를 돌려준다. 파일 끝이면 그보다 적거나 0 이하. */
    fun readAt(position: Long, buf: ByteArray, off: Int, len: Int): Int
}

class ArrayByteReader(private val data: ByteArray) : ByteReader {
    override val size: Long get() = data.size.toLong()
    override fun readAt(position: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (position >= data.size) return -1
        val n = minOf(len.toLong(), data.size - position).toInt()
        data.copyInto(buf, off, position.toInt(), position.toInt() + n)
        return n
    }
}

/** 파일 채널에서 위치를 지정해 읽는다(10GB가 넘는 파일도 그대로). 원본(content://)의 파일 설명자에도 쓴다. */
class ChannelByteReader(private val channel: FileChannel, private val onClose: () -> Unit = { channel.close() }) : ByteReader, Closeable {
    override val size: Long = channel.size()
    override fun readAt(position: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (position >= size) return -1
        val bb = ByteBuffer.wrap(buf, off, len)
        var total = 0
        while (bb.hasRemaining()) {
            val n = channel.read(bb, position + total)
            if (n <= 0) break
            total += n
        }
        return if (total == 0) -1 else total
    }

    override fun close() = onClose()

    companion object {
        fun open(file: File): ChannelByteReader {
            val raf = RandomAccessFile(file, "r")
            return ChannelByteReader(raf.channel) { raf.close() }
        }
    }
}

/** [base] 위에 [patches]를 덧씌워 읽는다. 고친 뒤의 모습을 파일을 건드리지 않고 미리 확인할 때 쓴다. */
class PatchedByteReader(private val base: ByteReader, private val patches: List<Mp4Patch>) : ByteReader {
    override val size: Long get() = base.size
    override fun readAt(position: Long, buf: ByteArray, off: Int, len: Int): Int {
        val n = base.readAt(position, buf, off, len)
        if (n <= 0) return n
        for (p in patches) {
            val from = maxOf(p.position, position)
            val to = minOf(p.position + p.bytes.size, position + n)
            for (i in from until to) buf[off + (i - position).toInt()] = p.bytes[(i - p.position).toInt()]
        }
        return n
    }
}

/** MP4의 맨 위 상자 하나. [toEnd]는 크기 칸이 0("파일 끝까지")이었다는 뜻. */
data class Mp4Box(val type: String, val offset: Long, val size: Long, val headerSize: Int, val toEnd: Boolean = false) {
    val end: Long get() = offset + size
}

/** 사본의 [position]에 [bytes]를 덮어쓴다. */
class Mp4Patch(val position: Long, val bytes: ByteArray) {
    override fun equals(other: Any?) = other is Mp4Patch && other.position == position && other.bytes.contentEquals(bytes)
    override fun hashCode() = 31 * position.hashCode() + bytes.contentHashCode()
    override fun toString() = "Mp4Patch($position, ${bytes.joinToString("") { "%02x".format(it) }})"
}

/** 맨 위 상자를 차례로 따라가다 멈춘 이유. 안드로이드 기본 분석기와 Media3도 같은 방법으로 moov를 찾는다. */
sealed interface Mp4Stop {
    data object ReachedMoov : Mp4Stop
    /** 상자 경계에서 파일이 끝났다(그때까지 moov 없음). */
    data object EndOfFile : Mp4Stop
    /** 크기가 0(파일 끝까지)인 상자: 그 뒤는 볼 수 없다. */
    data class ExtendsToEnd(val box: Mp4Box) : Mp4Stop
    /** 상자가 파일보다 길다: 파일이 잘렸거나 크기 칸이 틀렸다. */
    data class PastEnd(val box: Mp4Box) : Mp4Stop
    /** 상자 머리가 0으로 비어 있다(다 받지 못한 다운로드에서 흔하다). */
    data class Zeros(val offset: Long) : Mp4Stop
    /** 상자 머리로 읽을 수 없는 값. */
    data class Garbage(val offset: Long) : Mp4Stop
}

sealed interface Mp4Verdict {
    /** MP4가 아니다(MKV·TS 등): 판단하지 않는다. */
    data object NotMp4 : Mp4Verdict
    data object Ok : Mp4Verdict
    /** moov는 있는데 상자 크기가 틀려 분석기가 못 찾는다: [patches]로 (사본만) 고치면 된다. */
    data class Repairable(val moovOffset: Long, val patches: List<Mp4Patch>) : Mp4Verdict
    /** moov는 있지만 제자리에서 고칠 방법이 없다. */
    data class Unreachable(val moovOffset: Long) : Mp4Verdict
    /** 영상 정보(moov)가 없다: 다운로드가 덜 됐거나 저장이 중간에 끊긴 파일. 소리를 꺼낼 수 없다. */
    data object NoMoov : Mp4Verdict
}

data class Mp4Report(
    val fileSize: Long,
    val boxes: List<Mp4Box>,
    val stop: Mp4Stop,
    val verdict: Mp4Verdict,
    /** 이 위치부터 파일 끝까지 0으로 비어 있다(표본 검사). */
    val zeroTailFrom: Long?,
    /** 파일 전체에서 고르게 뽑은 표본 중 0으로 비어 있는 비율(%). 압축된 영상에는 0으로만 된 구간이 거의 없다. */
    val zeroPercent: Int,
    /** MP4가 아닐 때 앞부분 바이트(16진수, 예: "47 40 00 10"). */
    val head: String = "",
    /** MP4가 아닐 때 앞부분 표지로 알아낸 실제 형식(모르면 null). */
    val container: String? = null,
) {
    /** 화면에 보여 줄 한두 줄 요약. */
    fun describe(): String = buildString {
        if (verdict == Mp4Verdict.NotMp4) {
            val parts = mutableListOf("파일 구조: MP4 형식이 아님(${size(fileSize)})")
            container?.let { parts += "실제 형식: $it" }
            if (head.isNotEmpty()) parts += "앞 ${head.split(' ').size}바이트: $head"
            if (zeroPercent > 0) parts += "파일의 약 $zeroPercent%가 0으로 비어 있어요(다운로드가 덜 된 파일일 수 있어요)"
            append(parts.joinToString(". ", postfix = "."))
            return@buildString
        }
        val shown = if (boxes.size <= 8) boxes else boxes.take(6) + boxes.takeLast(2)
        val sentences = mutableListOf(
            "파일 구조(${size(fileSize)}): " + shown.joinToString(" · ") { b -> if (b.toEnd) "${b.type}(크기 0: 끝까지)" else "${b.type} ${size(b.size)}" },
        )
        val moovCut = (stop as? Mp4Stop.PastEnd)?.box?.type == "moov"
        when (val s = stop) {
            is Mp4Stop.PastEnd -> sentences += when {
                moovCut -> "영상 정보(moov)가 잘렸어요(${size(s.box.end)}까지 있어야 하는데 ${size(fileSize)}에서 끝나요)"
                verdict == Mp4Verdict.NoMoov -> "${s.box.type}이 ${size(s.box.end)}까지여야 하는데 ${size(fileSize)}에서 끝나요(파일이 잘렸어요)"
                // moov가 따로 멀쩡히 있으면 파일이 잘린 게 아니라 크기 칸이 틀린 것이다.
                else -> "${s.box.type} 크기 칸이 파일보다 커요(${size(s.box.end)} / 파일 ${size(fileSize)})"
            }
            // 0으로 빈 꼬리는 아래에서 한 번만 말한다.
            is Mp4Stop.Zeros -> if (zeroTailFrom != s.offset) sentences += "${size(s.offset)} 지점의 상자 정보가 0으로 비어 있어요"
            is Mp4Stop.Garbage -> sentences += "${size(s.offset)} 지점의 상자 정보가 망가졌어요"
            Mp4Stop.ReachedMoov, Mp4Stop.EndOfFile, is Mp4Stop.ExtendsToEnd -> {}
        }
        zeroTailFrom?.let { sentences += "${size(it)} 지점부터 끝까지 0으로 비어 있어요(다운로드가 덜 된 파일로 보여요)" }
        when (val v = verdict) {
            Mp4Verdict.Ok, Mp4Verdict.NotMp4 -> {}
            is Mp4Verdict.Repairable -> sentences += "영상 정보(moov)는 ${size(v.moovOffset)} 지점에 있어요(상자 크기만 틀림, 고칠 수 있음)"
            is Mp4Verdict.Unreachable -> sentences += "영상 정보(moov)는 ${size(v.moovOffset)} 지점에 있지만 제자리에서 고칠 수 없는 구조예요"
            Mp4Verdict.NoMoov -> if (!moovCut) {
                sentences += "영상 정보(moov)가 없어요" + if (stop is Mp4Stop.ExtendsToEnd) ". 녹화·변환·저장이 끝나기 전에 멈춘 파일로 보여요" else ""
            }
        }
        if (zeroTailFrom == null && zeroPercent > 0) sentences += "파일의 약 $zeroPercent%가 0으로 비어 있어요(다운로드가 덜 된 파일일 수 있어요)"
        append(sentences.joinToString(". ", postfix = "."))
    }

    private fun size(bytes: Long): String = when {
        bytes >= GB -> String.format(Locale.ROOT, "%.1fGB", bytes.toDouble() / GB)
        bytes >= MB -> String.format(Locale.ROOT, "%.0fMB", bytes.toDouble() / MB)
        bytes >= KB -> String.format(Locale.ROOT, "%.0fKB", bytes.toDouble() / KB)
        else -> "${bytes}B"
    }

    private companion object {
        const val KB = 1024L
        const val MB = 1024L * 1024
        const val GB = 1024L * 1024 * 1024
    }
}

/**
 * MP4(ISO BMFF/QuickTime) 파일의 맨 위 상자 구조를 살펴, 분석기가 영상 정보(moov)를 찾을 수 있는지 판정한다.
 * 기본 분석기와 Media3는 상자 크기를 따라 moov를 찾으므로, 크기 칸이 틀리거나(0·잘못된 값) moov가 아예 없으면
 * "트랙 없음"이나 "Loading finished before preparation is complete"로 실패한다. 이때 파일 꼬리(와 머리)에서
 * moov를 직접 찾아, 크기 칸만 고치면 되는 경우 고칠 내용을 함께 돌려준다. 파일 크기에 제한은 없다(위치는 모두 Long).
 */
object Mp4Inspector {
    const val DEFAULT_TAIL_SCAN = 512L shl 20
    const val DEFAULT_HEAD_SCAN = 64L shl 20
    private const val SCAN_CHUNK = 1 shl 20
    private const val SAMPLE_BLOCK = 4096
    private const val SAMPLES = 64
    private const val TAIL_SAMPLES = 16
    private const val MAX_BOXES = 100_000
    private const val MAX_U32 = 0xFFFFFFFFL
    private val FIRST_TYPES = setOf("ftyp", "styp", "moov", "mdat", "free", "skip", "wide", "pnot", "uuid", "sidx", "moof", "meta", "junk")
    /** 앞에 낯선 상자가 붙어 있을 때 MP4로 인정하는 기준 상자. Media3도 앞 4KB에서 ftyp·mdat를 찾으면 MP4로 본다. */
    private val ANCHORS = setOf("ftyp", "styp", "moov", "mdat", "moof")
    private const val LEAD_SEARCH = 4096L
    private val RESIZABLE = setOf("mdat", "free", "skip", "wide")
    private val PADDING = setOf("free", "skip", "wide")

    fun inspect(r: ByteReader, tailScan: Long = DEFAULT_TAIL_SCAN, headScan: Long = DEFAULT_HEAD_SCAN): Mp4Report {
        val walk = walk(r) ?: return Mp4Report(
            r.size, emptyList(), Mp4Stop.EndOfFile, Mp4Verdict.NotMp4, null, zeroPercent(r),
            head = ContainerSniffer.hex(r), container = ContainerSniffer.name(r),
        )
        val (boxes, stop) = walk
        val verdict = if (stop == Mp4Stop.ReachedMoov) {
            Mp4Verdict.Ok
        } else {
            val moov = findMoov(r, tailScan, headScan)
            when {
                moov == null -> Mp4Verdict.NoMoov
                else -> planRepair(r, boxes, stop, moov)?.let { Mp4Verdict.Repairable(moov.offset, it) } ?: Mp4Verdict.Unreachable(moov.offset)
            }
        }
        val zeroTail = (stop as? Mp4Stop.Zeros)?.offset?.takeIf { allZero(r, it, r.size, TAIL_SAMPLES) }
        return Mp4Report(r.size, boxes, stop, verdict, zeroTail, zeroPercent(r))
    }

    /**
     * 맨 위 상자를 따라간다. MP4가 아니면 null. 첫 상자가 낯선 종류여도 기본 분석기·Media3처럼 크기를 따라
     * 앞 4KB 안에서 ftyp·moov·mdat 같은 기준 상자에 닿으면 MP4로 보고, 앞에 붙은 상자는 그대로 목록에 넣는다.
     */
    private fun walk(r: ByteReader): Pair<List<Mp4Box>, Mp4Stop>? {
        val boxes = mutableListOf<Mp4Box>()
        var pos = 0L
        val h = ByteArray(16)
        var anchored = false
        while (boxes.size < MAX_BOXES) {
            if (pos >= r.size) return if (anchored) boxes to Mp4Stop.EndOfFile else null
            val got = readFully(r, pos, h, 16)
            if (got < 8) return if (anchored) boxes to Mp4Stop.Garbage(pos) else null
            val s32 = u32(h, 0)
            val printable = (4 until 8).all { h[it] in 0x20..0x7E }
            val type = (4 until 8).joinToString("") { if (h[it] in 0x20..0x7E) h[it].toInt().toChar().toString() else "?" }
            if (s32 == 0L && (4 until 8).all { h[it] == 0.toByte() }) return if (anchored) boxes to Mp4Stop.Zeros(pos) else null
            if (!anchored && printable && (type in ANCHORS || (boxes.isEmpty() && type in FIRST_TYPES))) anchored = true
            if (anchored && !printable) return boxes to Mp4Stop.Garbage(pos)
            val box = when {
                s32 == 1L -> {
                    val large = if (got < 16) -1L else u64(h, 8)
                    when {
                        large < 0 -> null
                        // 64비트 크기 칸을 0으로 남긴 채 멈춘 파일(크기를 나중에 채우는 저장 방식).
                        large == 0L -> Mp4Box(type, pos, r.size - pos, 16, toEnd = true)
                        large < 16 -> null
                        else -> Mp4Box(type, pos, large, 16)
                    }
                }
                s32 == 0L -> Mp4Box(type, pos, r.size - pos, 8, toEnd = true)
                s32 < 8 -> null
                else -> Mp4Box(type, pos, s32, 8)
            }
            if (!anchored) {
                // 앞에 붙은 낯선 상자: 크기가 온전하고 앞부분 안에서 끝나야 다음 상자를 볼 수 있다.
                if (box == null || box.toEnd || box.end >= LEAD_SEARCH) return null
                boxes += box
                pos = box.end
                continue
            }
            if (box == null) return boxes to Mp4Stop.Garbage(pos)
            boxes += box
            if (box.end > r.size) return boxes to Mp4Stop.PastEnd(box)
            if (type == "moov") return boxes to Mp4Stop.ReachedMoov
            if (box.toEnd) return boxes to Mp4Stop.ExtendsToEnd(box)
            pos = box.end
        }
        return boxes to Mp4Stop.Garbage(pos)
    }

    /** 파일 꼬리(없으면 머리)에서 진짜 moov 상자(mvhd와 trak을 품은)를 찾는다. 꼬리에서는 가장 뒤의 것을 고른다. */
    private fun findMoov(r: ByteReader, tailScan: Long, headScan: Long): Mp4Box? {
        val tailFrom = maxOf(0L, r.size - tailScan)
        scan(r, tailFrom, r.size).lastOrNull()?.let { return it }
        val headTo = minOf(headScan, tailFrom)
        return if (headTo > 0) scan(r, 0, headTo).firstOrNull() else null
    }

    private fun scan(r: ByteReader, from: Long, to: Long): List<Mp4Box> {
        val found = mutableListOf<Mp4Box>()
        val buf = ByteArray(SCAN_CHUNK + 3)
        var start = from
        while (start < to) {
            val want = minOf(buf.size.toLong(), to - start).toInt()
            val n = readFully(r, start, buf, want)
            if (n < 4) break
            for (i in 0..n - 4) {
                if (buf[i] == 'm'.code.toByte() && buf[i + 1] == 'o'.code.toByte() && buf[i + 2] == 'o'.code.toByte() && buf[i + 3] == 'v'.code.toByte()) {
                    val p = start + i - 4
                    if (p >= 0) moovAt(r, p)?.let { found += it }
                }
            }
            start += SCAN_CHUNK
        }
        return found.distinctBy { it.offset }
    }

    /** [p]에 파일 안에 온전히 들어 있는 moov가 있으면 그 상자. 자식 상자가 올바르고 mvhd와 trak이 있어야 한다. */
    private fun moovAt(r: ByteReader, p: Long): Mp4Box? {
        val h = ByteArray(16)
        val got = readFully(r, p, h, 16)
        if (got < 8 || String(h, 4, 4, Charsets.ISO_8859_1) != "moov") return null
        val s32 = u32(h, 0)
        val (size, hs) = when {
            s32 == 1L -> if (got < 16) return null else u64(h, 8) to 16
            s32 == 0L -> (r.size - p) to 8
            s32 < 8 -> return null
            else -> s32 to 8
        }
        if (size < hs || p + size > r.size) return null
        val types = mutableSetOf<String>()
        var c = p + hs
        val end = p + size
        while (c < end && types.size < 200) {
            if (readFully(r, c, h, 8) < 8) return null
            val cs = u32(h, 0)
            if (cs < 8 || c + cs > end || (4 until 8).any { h[it] !in 0x20..0x7E }) return null
            types += String(h, 4, 4, Charsets.ISO_8859_1)
            c += cs
        }
        return if ("mvhd" in types && "trak" in types) Mp4Box("moov", p, size, hs) else null
    }

    /**
     * moov 앞에서 걸린 상자(대개 mdat)의 크기를 moov 바로 앞까지로 바로잡는 덮어쓰기. 미디어 데이터와 위치는 그대로라
     * 샘플 위치표(stco/co64)도 그대로 맞는다. 4GB가 넘어 64비트 크기가 필요하면 바로 앞의 빈 상자(free 등) 8바이트를 쓴다.
     * 고친 모습을 다시 따라가 moov에 닿는지 확인된 것만 돌려준다.
     */
    private fun planRepair(r: ByteReader, boxes: List<Mp4Box>, stop: Mp4Stop, moov: Mp4Box): List<Mp4Patch>? {
        val target = when (stop) {
            is Mp4Stop.ExtendsToEnd -> stop.box
            is Mp4Stop.PastEnd -> stop.box
            is Mp4Stop.Zeros, is Mp4Stop.Garbage -> boxes.lastOrNull()
            Mp4Stop.EndOfFile, Mp4Stop.ReachedMoov -> null
        } ?: return null
        if (target.type !in RESIZABLE || moov.offset <= target.offset) return null
        val n = moov.offset - target.offset
        if (n < target.headerSize) return null
        val patches = when {
            target.headerSize == 16 -> listOf(Mp4Patch(target.offset + 8, u64Bytes(n)))
            n <= MAX_U32 -> listOf(Mp4Patch(target.offset, u32Bytes(n)))
            else -> {
                val prev = boxes.getOrNull(boxes.indexOf(target) - 1)
                    ?.takeIf { it.end == target.offset && it.type in PADDING && it.headerSize == 8 && !it.toEnd } ?: return null
                val start = target.offset - 8
                val header = u32Bytes(1) + target.type.toByteArray(Charsets.ISO_8859_1) + u64Bytes(moov.offset - start)
                when {
                    prev.size == 8L -> listOf(Mp4Patch(start, header))
                    prev.size >= 16 -> listOf(Mp4Patch(prev.offset, u32Bytes(prev.size - 8)), Mp4Patch(start, header))
                    else -> return null
                }
            }
        }
        val after = walk(PatchedByteReader(r, patches)) ?: return null
        return patches.takeIf { after.second == Mp4Stop.ReachedMoov && after.first.last().offset == moov.offset }
    }

    private fun zeroPercent(r: ByteReader): Int {
        if (r.size <= 0) return 0
        var zeros = 0
        var total = 0
        val block = minOf(SAMPLE_BLOCK.toLong(), r.size).toInt()
        val buf = ByteArray(block)
        for (i in 0 until SAMPLES) {
            val pos = (r.size - block) * i / (SAMPLES - 1)
            if (readFully(r, pos, buf, block) < block) continue
            total++
            if (buf.all { it == 0.toByte() }) zeros++
        }
        return if (total == 0) 0 else zeros * 100 / total
    }

    /** [from]~[to] 사이에서 고르게 뽑은 표본이 모두 0인가. */
    private fun allZero(r: ByteReader, from: Long, to: Long, samples: Int): Boolean {
        if (to <= from) return false
        val buf = ByteArray(SAMPLE_BLOCK)
        for (i in 0 until samples) {
            val pos = from + (to - from - 1) * i / maxOf(1, samples - 1)
            val n = readFully(r, pos, buf, minOf(SAMPLE_BLOCK.toLong(), to - pos).toInt())
            if (n <= 0) return false
            for (k in 0 until n) if (buf[k] != 0.toByte()) return false
        }
        return true
    }

    private fun readFully(r: ByteReader, pos: Long, buf: ByteArray, len: Int): Int {
        var total = 0
        while (total < len) {
            val n = r.readAt(pos + total, buf, total, len - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) shl 24) or ((b[o + 1].toLong() and 0xFF) shl 16) or ((b[o + 2].toLong() and 0xFF) shl 8) or (b[o + 3].toLong() and 0xFF)

    private fun u64(b: ByteArray, o: Int): Long = (u32(b, o) shl 32) or u32(b, o + 4)

    private fun u32Bytes(v: Long) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    private fun u64Bytes(v: Long) = u32Bytes(v ushr 32) + u32Bytes(v and MAX_U32)
}

/** 앱이 만든 사본에만 쓴다(원본은 절대 건드리지 않는다). */
object Mp4Repair {
    /**
     * 사본을 검사해 상자 크기 칸만 틀렸으면 그 자리에서 고치고 다시 검사한 결과를, 아니면 검사 결과를 그대로 돌려준다.
     * 고친 파일은 기본 분석기·Media3·편집 화면 플레이어가 모두 보통 MP4로 읽는다.
     */
    fun fixInPlace(file: File, tailScan: Long = Mp4Inspector.DEFAULT_TAIL_SCAN, headScan: Long = Mp4Inspector.DEFAULT_HEAD_SCAN): Mp4Report {
        val report = ChannelByteReader.open(file).use { Mp4Inspector.inspect(it, tailScan, headScan) }
        val v = report.verdict as? Mp4Verdict.Repairable ?: return report
        apply(file, v.patches)
        return ChannelByteReader.open(file).use { Mp4Inspector.inspect(it, tailScan, headScan) }
    }

    fun apply(file: File, patches: List<Mp4Patch>) {
        RandomAccessFile(file, "rw").use { raf ->
            for (p in patches) {
                raf.seek(p.position)
                raf.write(p.bytes)
            }
            raf.fd.sync()
        }
    }
}
