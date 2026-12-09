package com.subtitlemaker.app.video

import java.io.ByteArrayOutputStream
import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 목차(PAT/PMT)가 빠졌거나 앞에 쓰레기가 붙은 MPEG-TS는 안드로이드 기본 분석기가 트랙 0개, Media3가
 * "Loading finished before preparation is complete"로 실패한다. 그런 TS에서도 소리 패킷을 직접 골라 꺼낸다.
 */
class MpegTsTest {
    /** 테스트용 작은 TS 묶기. 연속 카운터·적응 필드 채우기·192바이트 패킷까지 실제 규격대로 만든다. */
    private class Mux(private val packetSize: Int = 188) {
        private val out = ByteArrayOutputStream()
        private val cc = IntArray(8192)

        fun packet(pid: Int, pusi: Boolean, payload: ByteArray, scrambled: Boolean = false) {
            require(payload.size <= 184)
            if (packetSize == 192) out.write(byteArrayOf(0, 0, 0, 0))
            val afc = if (payload.size == 184) 1 else 3
            out.write(0x47)
            out.write((if (pusi) 0x40 else 0) or ((pid shr 8) and 0x1F))
            out.write(pid and 0xFF)
            out.write((if (scrambled) 0x80 else 0) or (afc shl 4) or (cc[pid] and 0x0F))
            cc[pid]++
            if (afc == 3) {
                val afLen = 183 - payload.size
                out.write(afLen)
                if (afLen > 0) {
                    out.write(0x00)
                    repeat(afLen - 1) { out.write(0xFF) }
                }
            }
            out.write(payload)
        }

        private fun section(tableId: Int, body: ByteArray): ByteArray {
            val len = body.size + 4 // CRC (검사하지 않으므로 0)
            return byteArrayOf(0, tableId.toByte(), (0xB0 or (len shr 8)).toByte(), len.toByte()) + body + ByteArray(4)
        }

        fun pat(pmtPid: Int) = packet(0, true, padded(section(0x00, byteArrayOf(0, 1, 0xC1.toByte(), 0, 0, 0, 1, (0xE0 or (pmtPid shr 8)).toByte(), pmtPid.toByte()))))

        fun pmt(pmtPid: Int, streams: List<Pair<Int, Int>>) {
            var body = byteArrayOf(0, 1, 0xC1.toByte(), 0, 0, 0xE1.toByte(), 0x00, 0xF0.toByte(), 0x00)
            for ((pid, type) in streams) body += byteArrayOf(type.toByte(), (0xE0 or (pid shr 8)).toByte(), pid.toByte(), 0xF0.toByte(), 0x00)
            packet(pmtPid, true, padded(section(0x02, body)))
        }

        private fun padded(b: ByteArray) = b + ByteArray(184 - b.size) { 0xFF.toByte() }

        /** PES 하나를 TS 패킷들로 나눈다. [firstMax]로 첫 패킷의 내용 길이를 줄여 PES 머리가 패킷 사이에 갈리게 할 수 있다. */
        fun pes(pid: Int, streamId: Int, data: ByteArray, scrambled: Boolean = false, firstMax: Int = 184) {
            val header = byteArrayOf(0, 0, 1, streamId.toByte(), 0, 0, 0x80.toByte(), 0x80.toByte(), 5, 0x21, 0, 1, 0, 1)
            var rest = header + data
            var first = true
            while (rest.isNotEmpty()) {
                val n = minOf(rest.size, if (first) firstMax else 184)
                packet(pid, first, rest.copyOfRange(0, n), scrambled)
                rest = rest.copyOfRange(n, rest.size)
                first = false
            }
        }

        fun raw(b: ByteArray) = out.write(b)
        fun bytes(): ByteArray = out.toByteArray()
    }

    /** 0xFF가 없는 내용이라 우연한 동기 신호가 생기지 않는 ADTS AAC 프레임(48kHz 스테레오 LC). */
    private fun adts(payload: Int, seed: Int): ByteArray {
        val fl = 7 + payload
        val h = byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(), 0x4C, (0x80 or ((fl shr 11) and 3)).toByte(),
            ((fl shr 3) and 0xFF).toByte(), (((fl and 7) shl 5) or 0x1F).toByte(), 0xFC.toByte(),
        )
        return h + ByteArray(payload) { ((seed * 7 + it) % 200).toByte() }
    }

    /** MPEG-1 Layer III 128kbps 44.1kHz 프레임(417바이트). */
    private fun mp3(seed: Int) = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64) + ByteArray(413) { ((seed + it) % 200).toByte() }

    private val frames = (0 until 60).map { adts(150 + (it * 37) % 300, it) }
    private val aacEs = frames.reduce(ByteArray::plus)

    /** 프레임 3개씩 PES 하나. 영상 PES도 섞는다. */
    private fun mux(
        tables: Boolean,
        packetSize: Int = 188,
        audioScrambled: Boolean = false,
        firstMax: Int = 184,
        audioFrames: List<ByteArray> = frames,
        audioStreamId: Int = 0xC0,
    ): ByteArray {
        val m = Mux(packetSize)
        if (tables) {
            m.pat(0x1000)
            m.pmt(0x1000, listOf(0x100 to 0x1B, 0x101 to 0x0F))
        }
        audioFrames.chunked(3).forEachIndexed { i, group ->
            m.pes(0x100, 0xE0, ByteArray(400) { ((i + it) % 250).toByte() })
            m.pes(0x101, audioStreamId, group.reduce(ByteArray::plus), audioScrambled, firstMax)
        }
        return m.bytes()
    }

    private fun copy(ts: ByteArray, onProgress: (Float) -> Unit = {}, checkActive: () -> Unit = {}): ByteArray {
        val r = ArrayByteReader(ts)
        val layout = MpegTs.layout(r)!!
        val audio = MpegTs.survey(r, layout).audio()!!
        return ByteArrayOutputStream().also { MpegTs.copyAudio(r, layout, audio, it, onProgress, checkActive) }.toByteArray()
    }

    /** ADTS 스트림을 처음부터 끝까지 프레임 길이대로 따라갈 수 있는지(디코더가 그대로 읽을 수 있는지). */
    private fun adtsFrames(es: ByteArray): Int {
        var i = 0
        var n = 0
        while (i < es.size) {
            assertTrue("프레임 경계 $i 에 동기 신호가 없다", es[i] == 0xFF.toByte() && (es[i + 1].toInt() and 0xF6) == 0xF0)
            val fl = ((es[i + 3].toInt() and 3) shl 11) or ((es[i + 4].toInt() and 0xFF) shl 3) or ((es[i + 5].toInt() and 0xFF) shr 5)
            i += fl
            n++
        }
        assertEquals(es.size, i)
        return n
    }

    // ---- 배치 찾기 ----

    @Test fun layout_findsSyncEvery188Bytes() = assertEquals(TsLayout(188, 0), MpegTs.layout(ArrayByteReader(mux(tables = true))))

    @Test fun layout_skipsLeadingJunk() {
        val junk = ByteArray(100) { (it * 13 + 5).toByte() }
        assertEquals(TsLayout(188, 100), MpegTs.layout(ArrayByteReader(junk + mux(tables = false))))
    }

    @Test fun layout_reads192BytePackets() = assertEquals(TsLayout(192, 4), MpegTs.layout(ArrayByteReader(mux(tables = true, packetSize = 192))))

    @Test fun layout_isNullForOtherFiles() {
        val mp4 = byteArrayOf(0, 0, 0, 0x20) + "ftypisom".toByteArray() + ByteArray(5000) { (it % 120).toByte() }
        assertNull(MpegTs.layout(ArrayByteReader(mp4)))
        assertNull(MpegTs.layout(ArrayByteReader(ByteArray(0))))
        assertNull(MpegTs.layout(ArrayByteReader(ByteArray(188 * 3) { 0x47 }.also { it[188] = 0 })))
    }

    // ---- 살펴보기 ----

    @Test fun survey_withTables_namesStreams() {
        val s = MpegTs.survey(ArrayByteReader(mux(tables = true)), TsLayout(188, 0))
        assertTrue(s.hasPat)
        assertTrue(s.hasPmt)
        val audio = s.audio()!!
        assertEquals(0x101, audio.pid)
        assertEquals(AudioEs.AAC, audio.audio)
        assertTrue(s.streams.single { it.pid == 0x100 }.isVideo)
        assertTrue(s.describe(), s.describe().contains("목차(PAT/PMT) 있음"))
    }

    @Test fun survey_withoutTables_stillFindsAudioFromPesHeaders() {
        val s = MpegTs.survey(ArrayByteReader(mux(tables = false)), TsLayout(188, 0))
        assertFalse(s.hasPat)
        assertFalse(s.hasPmt)
        assertEquals(AudioEs.AAC, s.audio()!!.audio)
        assertEquals(0x101, s.audio()!!.pid)
        assertTrue(s.describe(), s.describe().contains("목차(PAT/PMT) 없음"))
        assertTrue(s.describe(), s.describe().contains("0x101") && s.describe().contains("AAC"))
    }

    @Test fun survey_scrambled_hasNoUsableAudio_andSaysEncrypted() {
        val s = MpegTs.survey(ArrayByteReader(mux(tables = true, audioScrambled = true)), TsLayout(188, 0))
        assertNull(s.audio())
        assertTrue(s.describe(), s.describe().contains("암호화"))
    }

    @Test fun survey_detectsAc3Eac3AndDtsInPrivateStream() {
        fun first(bytes: ByteArray) = MpegTs.survey(ArrayByteReader(mux(tables = false, audioFrames = List(6) { bytes }, audioStreamId = 0xBD)), TsLayout(188, 0))
            .streams.single { it.pid == 0x101 }.audio
        val ac3 = byteArrayOf(0x0B, 0x77, 0x12, 0x34, 0x08, 0x40) + ByteArray(120) { 5 }
        val eac3 = byteArrayOf(0x0B, 0x77, 0x00, 0x7F, 0x30, 0x80.toByte()) + ByteArray(120) { 5 }
        val dts = byteArrayOf(0x7F, 0xFE.toByte(), 0x80.toByte(), 0x01) + ByteArray(120) { 5 }
        assertEquals(AudioEs.AC3, first(ac3))
        assertEquals(AudioEs.EAC3, first(eac3))
        assertEquals(AudioEs.DTS, first(dts))
    }

    @Test fun audio_prefersDecodableStreamWithMostPackets() {
        val m = Mux()
        val dts = byteArrayOf(0x7F, 0xFE.toByte(), 0x80.toByte(), 0x01) + ByteArray(1000) { 5 }
        repeat(10) { m.pes(0x102, 0xBD, dts) }
        repeat(3) { i -> m.pes(0x101, 0xC0, frames[i]) }
        repeat(5) { i -> m.pes(0x103, 0xC1, frames[i] + frames[i + 1]) }
        val s = MpegTs.survey(ArrayByteReader(m.bytes()), TsLayout(188, 0))
        assertEquals(0x103, s.audio()!!.pid)
    }

    // ---- 꺼내기 ----

    @Test fun copyAudio_rebuildsAdtsStream_withoutTables() = assertArrayEquals(aacEs, copy(mux(tables = false)))

    @Test fun copyAudio_handlesPesHeaderSplitAcrossPackets() = assertArrayEquals(aacEs, copy(mux(tables = true, firstMax = 4)))

    @Test fun copyAudio_reads192BytePackets() = assertArrayEquals(aacEs, copy(mux(tables = true, packetSize = 192)))

    @Test fun copyAudio_skipsLeadingJunk() = assertArrayEquals(aacEs, copy(ByteArray(100) { (it * 13 + 5).toByte() } + mux(tables = false)))

    @Test fun copyAudio_dropsBrokenFrame_afterLostPacket() {
        val ts = mux(tables = false)
        // 소리 PID(0x101)의 10번째 패킷을 빼낸다(전송 중 손실).
        val audioPackets = (0 until ts.size / 188).filter { k -> ((ts[k * 188 + 1].toInt() and 0x1F) shl 8 or (ts[k * 188 + 2].toInt() and 0xFF)) == 0x101 }
        val lost = audioPackets[10]
        val damaged = ts.copyOfRange(0, lost * 188) + ts.copyOfRange(lost * 188 + 188, ts.size)
        val es = copy(damaged)
        val n = adtsFrames(es)
        assertTrue("일부 프레임만 빠져야 한다: $n", n in 55..59)
    }

    @Test fun copyAudio_resyncsAfterGarbageBetweenPackets() {
        val ts = mux(tables = false)
        val cut = 40 * 188
        val damaged = ts.copyOfRange(0, cut) + ByteArray(77) { (it * 3 + 1).toByte() } + ts.copyOfRange(cut, ts.size)
        val es = copy(damaged)
        assertEquals(60, adtsFrames(es))
    }

    @Test fun copyAudio_mp3_passesFramesThrough() {
        val mp3s = (0 until 12).map { mp3(it) }
        val m = Mux()
        mp3s.chunked(2).forEach { g -> m.pes(0x101, 0xC0, g.reduce(ByteArray::plus)) }
        val r = ArrayByteReader(m.bytes())
        val s = MpegTs.survey(r, TsLayout(188, 0))
        assertEquals(AudioEs.MPEG, s.audio()!!.audio)
        val out = ByteArrayOutputStream().also { MpegTs.copyAudio(r, TsLayout(188, 0), s.audio()!!, it) }.toByteArray()
        assertArrayEquals(mp3s.reduce(ByteArray::plus), out)
    }

    @Test fun copyAudio_reportsProgress_andStopsWhenCancelled() {
        val progress = mutableListOf<Float>()
        copy(mux(tables = false), onProgress = { progress += it })
        assertTrue(progress.isNotEmpty())
        assertEquals(1f, progress.last(), 0.0001f)
        try {
            copy(mux(tables = false), checkActive = { throw CancellationException("취소") })
            fail("취소가 전달되어야 한다")
        } catch (_: CancellationException) {
        }
    }

    // ---- 파일로 꺼내기: 소리 추출 단계가 이 파일을 기본 디코더(AAC·MP3)나 Media3(AC3·E-AC3)로 디코드한다 ----

    private fun tempDir(): java.io.File = java.nio.file.Files.createTempDirectory("ts-salvage").toFile().also { it.deleteOnExit() }

    @Test fun extractAudioFile_writesWholeAdtsStream_namedByCodec() {
        val dir = tempDir()
        val got = MpegTs.extractAudioFile(ArrayByteReader(mux(tables = false)), dir)
        assertEquals(AudioEs.AAC, got.audio)
        assertEquals(0x101, got.stream)
        assertEquals(dir, got.file.parentFile)
        assertTrue(got.file.name, got.file.name.endsWith(".aac"))
        assertArrayEquals(aacEs, got.file.readBytes())
    }

    @Test fun extractAudioFile_withoutUsableAudio_explainsTheStream_andLeavesNoFile() {
        val dir = tempDir()
        try {
            MpegTs.extractAudioFile(ArrayByteReader(mux(tables = true, audioScrambled = true)), dir)
            fail("꺼낼 소리가 없으면 실패해야 한다")
        } catch (e: java.io.IOException) {
            assertTrue(e.message, e.message!!.contains("암호화된 패킷"))
        }
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun extractAudioFile_notTs_fails() {
        try {
            MpegTs.extractAudioFile(ArrayByteReader(ByteArray(5000) { 1 }), tempDir())
            fail("TS가 아니면 실패해야 한다")
        } catch (e: java.io.IOException) {
            assertTrue(e.message, e.message!!.contains("MPEG-TS"))
        }
    }

    @Test fun extractAudioFile_cancelled_deletesPartialFile() {
        val dir = tempDir()
        try {
            MpegTs.extractAudioFile(ArrayByteReader(mux(tables = false)), dir, checkActive = { throw CancellationException("취소") })
            fail("취소가 전달되어야 한다")
        } catch (_: CancellationException) {
        }
        assertEquals(0, dir.listFiles()!!.size)
    }
}
