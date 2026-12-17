package com.subtitlemaker.app.video

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * H.264 영상과 AAC 소리를 담은 MPEG-PS는 안드로이드 기본 분석기가 트랙 0개(0xE0을 MPEG-2 영상, 0xC0을 MP3로 여김),
 * Media3가 "Loading finished before preparation is complete"로 실패한다. 그런 PS에서도 소리 패킷을 직접 꺼낸다.
 */
class MpegPsTest {
    /** 테스트용 PS 묶기. MPEG-2(14바이트 묶음 머리)와 MPEG-1(12바이트, 채움 바이트가 있는 PES 머리)을 모두 만든다. */
    private class PsMux(private val mpeg1: Boolean) {
        private val out = ByteArrayOutputStream()

        fun pack() = out.write(
            if (mpeg1) byteArrayOf(0, 0, 1, 0xBA.toByte(), 0x21, 0, 1, 0, 1, 0x80.toByte(), 0x1B, 0x83.toByte())
            else byteArrayOf(0, 0, 1, 0xBA.toByte(), 0x44, 0, 4, 0, 4, 1, 1, 0x89.toByte(), 0xC3.toByte(), 0xF8.toByte()),
        )

        fun pes(sid: Int, payload: ByteArray, pts: Long = 0) {
            val header = if (mpeg1) byteArrayOf(0xFF.toByte(), 0xFF.toByte()) + ptsBytes(pts)
            else byteArrayOf(0x81.toByte(), 0x80.toByte(), 5) + ptsBytes(pts)
            val len = header.size + payload.size
            out.write(byteArrayOf(0, 0, 1, sid.toByte(), (len shr 8).toByte(), len.toByte()))
            out.write(header)
            out.write(payload)
        }

        fun raw(b: ByteArray) = out.write(b)
        fun bytes(): ByteArray = out.toByteArray()
    }

    /** 0xFF가 없는 내용이라 우연한 동기 신호가 생기지 않는 ADTS AAC 프레임. */
    private fun adts(payload: Int, seed: Int): ByteArray {
        val fl = 7 + payload
        val h = byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(), 0x4C, (0x80 or ((fl shr 11) and 3)).toByte(),
            ((fl shr 3) and 0xFF).toByte(), (((fl and 7) shl 5) or 0x1F).toByte(), 0xFC.toByte(),
        )
        return h + ByteArray(payload) { ((seed * 7 + it) % 200).toByte() }
    }

    /** AC3 프레임(48kHz, bsid 8). */
    private fun ac3(seed: Int) = byteArrayOf(0x0B, 0x77, 0, 0, 0x14, 0x40) + ByteArray(250) { ((seed + it) % 200).toByte() }

    private val frames = (0 until 60).map { adts(150 + (it * 37) % 300, it) }
    private val aacEs = frames.reduce(ByteArray::plus)

    /** 48kHz AAC 프레임 3개(PES 하나)의 길이(90kHz 틱). */
    private val tick = 5760L

    private fun SalvagedAudio.joined(): ByteArray = segments.map { it.file.readBytes() }.fold(ByteArray(0), ByteArray::plus)

    /** 묶음마다 영상 PES 하나와 소리 PES 하나(프레임 3개). [dvdSub]가 있으면 비공개 스트림 1의 하위 스트림 머리(4바이트)를 붙인다. */
    private fun ps(
        mpeg1: Boolean = false,
        audioFrames: List<ByteArray> = frames,
        audioSid: Int = 0xC0,
        dvdSub: Int? = null,
        garbageAfterPack: Int = -1,
        withAudio: Boolean = true,
        gapBefore: Int = -1,
        gapBytes: Int = 0,
        missingSec: Long = 0,
    ): ByteArray {
        val m = PsMux(mpeg1)
        audioFrames.chunked(3).forEachIndexed { i, group ->
            if (i == gapBefore) m.raw(ByteArray(gapBytes))
            val pts = i * tick + if (gapBefore in 0..i) missingSec * 90_000 else 0
            m.pack()
            m.pes(0xE0, ByteArray(400) { ((i + it) % 250).toByte() }, pts)
            val es = group.reduce(ByteArray::plus)
            if (withAudio) m.pes(audioSid, if (dvdSub != null) byteArrayOf(dvdSub.toByte(), 3, 0, 1) + es else es, pts)
            if (i == garbageAfterPack) m.raw(ByteArray(300) { (it * 13 + 7).toByte() })
        }
        return m.bytes()
    }

    private fun tempDir(): java.io.File = java.nio.file.Files.createTempDirectory("ps-salvage").toFile().also { it.deleteOnExit() }

    // ---- 찾기 ----

    @Test fun find_atStart() = assertEquals(0L, MpegPs.find(ArrayByteReader(ps())))

    @Test fun find_skipsLeadingJunk() {
        val junk = ByteArray(100) { (it * 13 + 5).toByte() }
        assertEquals(100L, MpegPs.find(ArrayByteReader(junk + ps())))
    }

    @Test fun find_isNullForOtherFiles() {
        assertNull(MpegPs.find(ArrayByteReader(ByteArray(188 * 10) { i -> if (i % 188 == 0) 0x47 else 1 })))
        assertNull(MpegPs.find(ArrayByteReader(ByteArray(5000) { (it * 31 + 7).toByte() })))
        assertNull(MpegPs.find(ArrayByteReader(ByteArray(0))))
    }

    // ---- 훑어보기 ----

    @Test fun survey_findsAacInMpegAudioStream_andNamesStreams() {
        val r = ArrayByteReader(ps())
        val s = MpegPs.survey(r, 0)
        assertEquals(0xC0, s.audio()!!.id)
        assertEquals(AudioEs.AAC, s.audio()!!.audio)
        val d = s.describe()
        assertTrue(d, d.contains("MPEG-PS(MPEG-2)"))
        assertTrue(d, d.contains("영상 스트림 0xE0"))
        assertTrue(d, d.contains("소리 스트림 0xC0(AAC)"))
    }

    @Test fun survey_withoutAudio_saysSo() {
        val d = MpegPs.survey(ArrayByteReader(ps(withAudio = false)), 0).describe()
        assertTrue(d, d.contains("꺼낼 수 있는 소리 스트림을 찾지 못했어요"))
    }

    // ---- 꺼내기 ----

    @Test fun extractAudio_rebuildsAdtsStream() {
        val dir = tempDir()
        val got = MpegPs.extractAudio(ArrayByteReader(ps()), dir)
        assertEquals(AudioEs.AAC, got.audio)
        assertEquals(0xC0, got.stream)
        assertTrue(got.segments.single().file.name, got.segments.single().file.name.endsWith(".aac"))
        assertArrayEquals(aacEs, got.joined())
    }

    @Test fun extractAudio_mpeg1Packs_withStuffing() =
        assertArrayEquals(aacEs, MpegPs.extractAudio(ArrayByteReader(ps(mpeg1 = true)), tempDir()).joined())

    @Test fun extractAudio_skipsLeadingJunk() {
        val junk = ByteArray(100) { (it * 13 + 5).toByte() }
        assertArrayEquals(aacEs, MpegPs.extractAudio(ArrayByteReader(junk + ps()), tempDir()).joined())
    }

    @Test fun extractAudio_ac3InPrivateStream_dropsDvdSubstreamHeader() {
        val ac3Frames = (0 until 30).map { ac3(it) }
        val got = MpegPs.extractAudio(ArrayByteReader(ps(audioFrames = ac3Frames, audioSid = 0xBD, dvdSub = 0x80)), tempDir())
        assertEquals(AudioEs.AC3, got.audio)
        assertTrue(got.segments.single().file.name, got.segments.single().file.name.endsWith(".ac3"))
        assertArrayEquals(ac3Frames.reduce(ByteArray::plus), got.joined())
    }

    @Test fun extractAudio_resyncsAfterGarbageBetweenPacks() =
        assertArrayEquals(aacEs, MpegPs.extractAudio(ArrayByteReader(ps(garbageAfterPack = 5)), tempDir()).joined())

    @Test fun extractAudio_withoutAudio_explainsTheStream_andLeavesNoFile() {
        val dir = tempDir()
        try {
            MpegPs.extractAudio(ArrayByteReader(ps(withAudio = false)), dir)
            fail("꺼낼 소리가 없으면 실패해야 한다")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("MPEG-PS"))
        }
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun extractAudio_reportsProgress_andCancelDeletesPartialFile() {
        val progress = mutableListOf<Float>()
        MpegPs.extractAudio(ArrayByteReader(ps()), tempDir(), onProgress = { progress += it })
        assertEquals(1f, progress.last(), 0.0001f)
        val dir = tempDir()
        try {
            MpegPs.extractAudio(ArrayByteReader(ps()), dir, checkActive = { throw CancellationException("취소") })
            fail("취소가 전달되어야 한다")
        } catch (_: CancellationException) {
        }
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun extractAudio_continuesPastLongZeroFilledGap_atItsTime() {
        val got = MpegPs.extractAudio(ArrayByteReader(ps(gapBefore = 10, gapBytes = 17 shl 20, missingSec = 600)), tempDir())
        assertArrayEquals(aacEs, got.joined())
        assertEquals(2, got.segments.size)
        assertEquals(Pes.toUs(10 * tick + 600 * 90_000L), got.segments[1].startUs)
    }

    @Test fun timeSpanUs_isFirstToLastTimestamp_mpeg2AndMpeg1() {
        for (mpeg1 in listOf(false, true)) {
            val r = ArrayByteReader(ps(mpeg1 = mpeg1))
            assertEquals(Pes.toUs(19 * tick), MpegPs.timeSpanUs(r, 0))
        }
        val gapped = ArrayByteReader(ps(gapBefore = 10, gapBytes = 9 shl 20, missingSec = 600))
        assertEquals(Pes.toUs(19 * tick + 600 * 90_000L), MpegPs.timeSpanUs(gapped, 0))
    }
}
