package com.subtitlemaker.app.video

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TS·PS에서 꺼낸 소리를 조각 파일로 모은다. 재생 시각이 크게 뛰는 곳(다운로드가 덜 돼 0으로 채워진 구간 등)은
 * 새 조각을 그 시각에 열어, 디코드할 때 빈 구간을 무음으로 채울 수 있게 한다. 그러지 않으면 뒤 자막이 모두 앞당겨진다.
 */
class EsCollectorTest {
    private fun dir(): File = Files.createTempDirectory("es-collect").toFile().also { it.deleteOnExit() }

    /** 0xFF가 없는 내용의 ADTS 프레임. [sf]: 샘플레이트 번호(3 = 48kHz, 4 = 44.1kHz). */
    private fun adts(payload: Int, seed: Int, sf: Int = 3): ByteArray {
        val fl = 7 + payload
        val h = byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(), (0x40 or (sf shl 2)).toByte(), (0x80 or ((fl shr 11) and 3)).toByte(),
            ((fl shr 3) and 0xFF).toByte(), (((fl and 7) shl 5) or 0x1F).toByte(), 0xFC.toByte(),
        )
        return h + ByteArray(payload) { ((seed * 7 + it) % 200).toByte() }
    }

    /** 48kHz AAC 프레임 3개(=3072샘플 = 5760틱)를 PES 하나로. */
    private val tick = 5760L
    private val frames = (0 until 30).map { adts(100 + it * 3, it) }
    private fun group(k: Int) = frames.subList(k * 3, k * 3 + 3).reduce(ByteArray::plus)

    private fun EsCollector.feed(pts: Long?, data: ByteArray) {
        pes(pts)
        // PES 내용이 여러 조각으로 나뉘어 와도 된다.
        write(data, 0, data.size / 2)
        write(data, data.size / 2, data.size - data.size / 2)
    }

    @Test fun steadyClock_oneSegmentFromZero() {
        val c = EsCollector(dir(), "t", AudioEs.AAC)
        (0 until 10).forEach { c.feed(1000 + it * tick, group(it)) }
        c.finish()
        val s = c.segments()
        assertEquals(1, s.size)
        assertEquals(0L, s[0].startUs)
        assertArrayEquals(frames.reduce(ByteArray::plus), s[0].file.readBytes())
        assertEquals(0, c.gaps)
    }

    @Test fun forwardJump_opensSegmentAtItsTime() {
        val c = EsCollector(dir(), "t", AudioEs.AAC)
        (0 until 5).forEach { c.feed(1000 + it * tick, group(it)) }
        val jump = 1000 + 60 * 90_000L
        (5 until 10).forEach { c.feed(jump + (it - 5) * tick, group(it)) }
        c.finish()
        val s = c.segments()
        assertEquals(2, s.size)
        assertEquals(0L, s[0].startUs)
        assertEquals(60_000_000L, s[1].startUs)
        assertArrayEquals(frames.subList(0, 15).reduce(ByteArray::plus), s[0].file.readBytes())
        assertArrayEquals(frames.subList(15, 30).reduce(ByteArray::plus), s[1].file.readBytes())
        assertEquals(1, c.gaps)
    }

    @Test fun clockReset_continuesRightAfter_andLaterGapsCountFromThere() {
        val c = EsCollector(dir(), "t", AudioEs.AAC)
        (0 until 4).forEach { c.feed(1000 + it * tick, group(it)) }
        // 이어 붙인 녹화처럼 시각이 처음으로 돌아간다: 시각을 믿을 수 없으니 앞 조각 바로 뒤에 잇는다.
        (4 until 7).forEach { c.feed(500 + (it - 4) * tick, group(it)) }
        // 그 뒤 30초 빈 구간.
        (7 until 10).forEach { c.feed(500 + 2 * tick + 30 * 90_000L + (it - 7) * tick, group(it)) }
        c.finish()
        val s = c.segments()
        assertEquals(3, s.size)
        assertNull(s[1].startUs)
        // 새 시각 500은 앞 조각의 마지막 시각(1000 + 3*tick)에 맞춰지므로, 빈 구간 뒤 조각은 그 기준으로 놓인다.
        assertEquals(Pes.toUs(3 * tick + 2 * tick + 30 * 90_000L), s[2].startUs)
        assertEquals(1, c.resets)
        assertEquals(1, c.gaps)
    }

    @Test fun clockWrap_isNotAJump() {
        val c = EsCollector(dir(), "t", AudioEs.AAC)
        val start = (1L shl 33) - 2 * tick
        (0 until 6).forEach { c.feed((start + it * tick) % (1L shl 33), group(it)) }
        c.finish()
        assertEquals(1, c.segments().size)
        assertEquals(Pes.toUs(5 * tick), c.endUs)
    }

    @Test fun aacSettingsChange_opensContinuousSegment() {
        val c = EsCollector(dir(), "t", AudioEs.AAC)
        val other = (0 until 6).map { adts(120, it, sf = 4) }
        c.feed(0, group(0))
        c.feed(tick, group(1))
        c.feed(2 * tick, other.subList(0, 3).reduce(ByteArray::plus))
        c.feed(3 * tick, other.subList(3, 6).reduce(ByteArray::plus))
        c.finish()
        val s = c.segments()
        assertEquals(2, s.size)
        assertNull(s[1].startUs)
        assertArrayEquals(other.reduce(ByteArray::plus), s[1].file.readBytes())
        assertEquals(1, c.settingChanges)
    }

    @Test fun otherCodecs_passThrough_andStillSplitOnJump() {
        val c = EsCollector(dir(), "t", AudioEs.AC3)
        val a = ByteArray(300) { (it % 100).toByte() }
        val b = ByteArray(200) { (it % 50).toByte() }
        c.feed(0, a)
        c.feed(10 * 90_000L, b)
        c.finish()
        val s = c.segments()
        assertEquals(2, s.size)
        assertArrayEquals(a, s[0].file.readBytes())
        assertArrayEquals(b, s[1].file.readBytes())
        assertTrue(s[1].file.name, s[1].file.name.endsWith(".ac3"))
        assertEquals(10_000_000L, s[1].startUs)
    }

    @Test fun withoutTimestamps_keepsOneSegment() {
        val c = EsCollector(dir(), "t", AudioEs.AAC)
        (0 until 10).forEach { c.feed(null, group(it)) }
        c.finish()
        assertEquals(1, c.segments().size)
        assertNull(c.endUs)
    }

    @Test fun abort_deletesEverything() {
        val d = dir()
        val c = EsCollector(d, "t", AudioEs.AAC)
        c.feed(0, group(0))
        c.feed(30 * 90_000L, group(1))
        c.feed(31 * 90_000L, group(2))
        c.abort()
        assertEquals(0, d.listFiles()!!.size)
    }

    @Test fun nothingWritten_noSegments() {
        val c = EsCollector(dir(), "t", AudioEs.AAC)
        c.pes(0)
        c.finish()
        assertTrue(c.segments().isEmpty())
        assertEquals(0L, c.written)
    }

    // AVI처럼 재생 시각이 없는 파일: 깨진 구간을 만나면 조각을 직접 나눈다(시작 시각은 나중에 따로 정한다).
    @Test fun cut_closesTheSegment_andTheNextOneFollowsOn() {
        val c = EsCollector(dir(), "t", AudioEs.MPEG)
        val a = ByteArray(300) { (it % 200).toByte() }
        val b = ByteArray(200) { (it % 90 + 7).toByte() }
        c.cut()
        c.write(a, 0, a.size)
        c.cut()
        c.cut()
        c.write(b, 0, b.size)
        c.finish()
        val s = c.segments()
        assertEquals(2, s.size)
        assertEquals(0L, s[0].startUs)
        assertNull(s[1].startUs)
        assertArrayEquals(a, s[0].file.readBytes())
        assertArrayEquals(b, s[1].file.readBytes())
        assertTrue(s[1].file.name, s[1].file.name.endsWith(".mp3"))
    }
}
