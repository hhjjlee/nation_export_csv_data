package com.subtitlemaker.app.video

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * AVI는 안드로이드 기본 분석기가 앞 몇 초만 내놓고 끝내거나(1.5GB 파일에서 소리 12.5초), Media3가 색인(idx1)을 찾다
 * EOFException으로 실패하는 파일이 있다. 색인과 머리말의 크기를 믿지 않고 청크를 처음부터 차례로 읽어 소리를 끝까지 꺼낸다.
 */
class AviTest {
    private fun le32(v: Long) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
    private fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
    private fun cc(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    /** 청크: 이름 4바이트 + 크기 + 내용. 내용이 홀수 바이트면 채움 바이트 하나가 붙는다([pad]를 끄면 안 붙이는 비표준 파일). */
    private fun chunk(id: String, data: ByteArray, pad: Boolean = true) =
        cc(id) + le32(data.size.toLong()) + data + if (pad && data.size % 2 == 1) byteArrayOf(0) else ByteArray(0)

    private fun list(type: String, body: ByteArray, id: String = "LIST", declared: Long = body.size + 4L) =
        cc(id) + le32(declared) + cc(type) + body

    private fun avih(frames: Long, usPerFrame: Long, streams: Int) = chunk(
        "avih",
        le32(usPerFrame) + le32(0) + le32(0) + le32(0x910) + le32(frames) + le32(0) + le32(streams.toLong()) + le32(0) +
            le32(320) + le32(240) + ByteArray(16),
    )

    private fun strh(type: String, scale: Long, rate: Long, length: Long, sampleSize: Long = 0, start: Long = 0) = chunk(
        "strh",
        cc(type) + ByteArray(4) + le32(0) + le16(0) + le16(0) + le32(0) + le32(scale) + le32(rate) + le32(start) + le32(length) +
            le32(0) + le32(0) + le32(sampleSize) + ByteArray(8),
    )

    private fun videoStrl(frames: Long, scale: Long = 1, rate: Long = 25) =
        list("strl", strh("vids", scale, rate, frames) + chunk("strf", ByteArray(40)))

    /** 초당 16000바이트(128kbps)로 적힌 소리 스트림: 640바이트가 0.04초(25fps의 한 프레임)다. [start]는 늦게 시작하는 바이트 수. */
    private fun audioStrl(tag: Int = 0x55, start: Long = 0) = list(
        "strl",
        strh("auds", 1, 16_000, 0, sampleSize = 1, start = start) +
            chunk("strf", le16(tag) + le16(2) + le32(44_100) + le32(16_000) + le16(1) + le16(0) + le16(0)),
    )

    private fun avi(
        movi: ByteArray,
        frames: Long,
        strls: List<ByteArray> = listOf(videoStrl(frames), audioStrl()),
        usPerFrame: Long = 40_000,
        mainFrames: Long = frames,
        odmlFrames: Long? = null,
        moviDeclared: Long = movi.size + 4L,
        after: ByteArray = chunk("idx1", ByteArray(64) { 0x10 }),
    ): ByteArray {
        val odml = odmlFrames?.let { list("odml", chunk("dmlh", le32(it) + ByteArray(244))) } ?: ByteArray(0)
        val hdrl = list("hdrl", avih(mainFrames, usPerFrame, strls.size) + strls.reduce(ByteArray::plus) + odml)
        val body = hdrl + chunk("JUNK", ByteArray(20)) + list("movi", movi, declared = moviDeclared) + after
        return cc("RIFF") + le32(body.size + 4L) + cc("AVI ") + body
    }

    // 내용은 0x80 이상의 바이트뿐이라, 우연히 청크 이름(글자·숫자)처럼 보이는 곳이 없다.
    private fun sound(k: Int, size: Int = 640) = ByteArray(size) { (0x80 + (k * 31 + it * 7) % 120).toByte() }
    private fun picture(k: Int, size: Int = 900) = ByteArray(size) { (0x80 + (k * 13 + it * 3) % 120).toByte() }

    /** 한 프레임 몫: 소리 청크(0.04초) 다음에 영상 청크. */
    private fun block(k: Int) = chunk("01wb", sound(k)) + chunk("00dc", picture(k))
    private val blockSize = block(0).size
    private fun blocks(range: IntRange) = range.map(::block).reduce(ByteArray::plus)
    private fun sounds(range: IntRange) = range.map { sound(it) }.reduce(ByteArray::plus)

    private fun moviStart(file: ByteArray) = Avi.read(ArrayByteReader(file))!!.moviStart!!.toInt()

    /** movi 안의 블록 [from]부터 [until] 앞까지를 0으로 덮는다(다운로드가 덜 된 조각). [shift]만큼 뒤로 밀어 청크 가운데에서 끊기게도 한다. */
    private fun ByteArray.zeroBlocks(from: Int, until: Int, shiftStart: Int = 0, shiftEnd: Int = 0): ByteArray {
        val s = moviStart(this)
        return copyOf().also { it.fill(0, s + from * blockSize + shiftStart, s + until * blockSize + shiftEnd) }
    }

    private fun tempDir(): File = Files.createTempDirectory("avi-salvage").toFile().also { it.deleteOnExit() }
    private fun SalvagedAudio.joined(): ByteArray = segments.map { it.file.readBytes() }.fold(ByteArray(0), ByteArray::plus)
    private fun extract(file: ByteArray, dir: File = tempDir()) = Avi.extractAudio(ArrayByteReader(file), dir)

    private fun assertNear(expectedUs: Long, actualUs: Long?) {
        assertTrue("기대 $expectedUs, 실제 $actualUs", actualUs != null && kotlin.math.abs(actualUs - expectedUs) <= 1_000)
    }

    // ---- 머리말 ----

    @Test fun read_parsesStreamsFrameRateAndLength() {
        val file = avi(blocks(0 until 100), frames = 100)
        val info = Avi.read(ArrayByteReader(file))!!
        assertEquals(listOf("vids", "auds"), info.streams.map { it.type })
        assertEquals(0, info.video!!.index)
        assertEquals(1, info.audio()!!.index)
        assertEquals(AudioEs.MPEG, info.audio()!!.audio)
        assertEquals(100L, info.frames)
        assertEquals(40_000.0, info.frameUs!!, 0.001)
        assertEquals(4_000_000L, info.durationUs)
        assertEquals("01wb", String(file, info.moviStart!!.toInt(), 4, Charsets.ISO_8859_1))
    }

    // 29.97fps: 머리말의 "프레임당 마이크로초"는 정수라 조금 틀리다. 스트림 머리의 비율(1001/30000)이 정확하다.
    @Test fun read_frameRateFromTheStreamHeader_isExact() {
        val file = avi(blocks(0 until 10), frames = 30_000, strls = listOf(videoStrl(30_000, 1001, 30_000), audioStrl()), usPerFrame = 33_366)
        val info = Avi.read(ArrayByteReader(file))!!
        assertEquals(1_001_000_000L, info.durationUs)
    }

    @Test fun read_withoutStreamRate_usesMicrosecondsPerFrame() {
        val file = avi(blocks(0 until 10), frames = 250, strls = listOf(videoStrl(250, 0, 0), audioStrl()))
        assertEquals(10_000_000L, Avi.read(ArrayByteReader(file))!!.durationUs)
    }

    // 1GB가 넘는 AVI(OpenDML)는 머리말의 프레임 수가 첫 부분만 센 값이다. 전체는 스트림 머리나 dmlh에 있다.
    @Test fun read_openDmlFile_usesTheLargestFrameCount() {
        val viaStream = avi(blocks(0 until 10), frames = 9_000, mainFrames = 1_200)
        assertEquals(9_000L, Avi.read(ArrayByteReader(viaStream))!!.frames)
        val viaDmlh = avi(blocks(0 until 10), frames = 1_200, odmlFrames = 9_000)
        assertEquals(9_000L, Avi.read(ArrayByteReader(viaDmlh))!!.frames)
    }

    @Test fun read_unknownLength_isNull() {
        val file = avi(blocks(0 until 10), frames = 0)
        val info = Avi.read(ArrayByteReader(file))!!
        assertEquals(0L, info.frames)
        assertNull(info.durationUs)
    }

    @Test fun read_isNullForOtherFiles() {
        assertNull(Avi.read(ArrayByteReader(ByteArray(0))))
        assertNull(Avi.read(ArrayByteReader(ByteArray(5000) { (it * 31 + 7).toByte() })))
        assertNull(Avi.read(ArrayByteReader(cc("RIFF") + le32(100) + cc("WAVE") + ByteArray(100))))
        assertNull(Avi.read(ArrayByteReader(cc("RIFF") + le32(100))))
    }

    @Test fun read_describesStreams() {
        val file = avi(blocks(0 until 10), frames = 10, strls = listOf(videoStrl(10), audioStrl(0x161), audioStrl(0x2001)))
        val d = Avi.read(ArrayByteReader(file))!!.describe()
        assertTrue(d, d.startsWith("AVI"))
        assertTrue(d, d.contains("영상 스트림 00"))
        assertTrue(d, d.contains("소리 스트림 01(WMA, 풀 수 없는 형식)"))
        assertTrue(d, d.contains("소리 스트림 02(DTS, 풀 수 없는 형식)"))
        assertTrue(d, d.contains("꺼낼 수 있는 소리 스트림을 찾지 못했어요"))
    }

    // ---- 꺼내기 ----

    @Test fun extractAudio_joinsSoundChunksInOrder() {
        val got = extract(avi(blocks(0 until 100), frames = 100))
        assertEquals(AudioEs.MPEG, got.audio)
        assertEquals(1, got.stream)
        val seg = got.segments.single()
        assertTrue(seg.file.name, seg.file.name.endsWith(".mp3"))
        assertEquals(0L, seg.startUs)
        assertArrayEquals(sounds(0 until 100), got.joined())
        assertTrue(got.notes.toString(), got.notes.first().contains("AVI 소리 스트림 01(MP3/MP2)"))
        assertTrue(got.notes.toString(), got.notes.none { it.contains("건너뛰") || it.contains("무음") || it.contains("패킷이 없") })
    }

    @Test fun extractAudio_oddSizedChunks_skipTheirPadByte() {
        val movi = (0 until 40).map { chunk("01wb", sound(it, 417 + it % 2)) + chunk("00dc", picture(it, 301 + it % 3)) }.reduce(ByteArray::plus)
        val got = extract(avi(movi, frames = 40))
        assertArrayEquals((0 until 40).map { sound(it, 417 + it % 2) }.reduce(ByteArray::plus), got.joined())
        assertEquals(1, got.segments.size)
    }

    // 홀수 크기 청크 뒤에 채움 바이트를 넣지 않는 비표준 파일도 그대로 이어 읽는다(깨진 구간으로 세지 않는다).
    @Test fun extractAudio_oddChunksWithoutPadByte_areNotHoles() {
        val movi = (0 until 40).map { chunk("01wb", sound(it, 417), pad = false) + chunk("00dc", picture(it, 301), pad = false) }.reduce(ByteArray::plus)
        val got = extract(avi(movi, frames = 40))
        assertArrayEquals((0 until 40).map { sound(it, 417) }.reduce(ByteArray::plus), got.joined())
        assertEquals(1, got.segments.size)
        assertTrue(got.notes.toString(), got.notes.none { it.contains("건너뛰") })
    }

    @Test fun extractAudio_readsInsideRecLists() {
        val movi = (0 until 30).map { list("rec ", block(it)) }.reduce(ByteArray::plus)
        val got = extract(avi(movi, frames = 30))
        assertArrayEquals(sounds(0 until 30), got.joined())
        assertEquals(1, got.segments.size)
    }

    // movi 안의 채움(JUNK)·색인 조각(ix00)·자막 스트림(02tx)·팔레트 변경(00pc)은 건너뛴다.
    @Test fun extractAudio_skipsChunksThatAreNotSound() {
        val movi = block(0) + chunk("JUNK", ByteArray(37)) + block(1) + chunk("ix00", ByteArray(120) { 0x33 }) + block(2) +
            chunk("02tx", ByteArray(51) { 0x41 }) + chunk("00pc", ByteArray(8) { 1 }) + block(3)
        val got = extract(avi(movi, frames = 4))
        assertArrayEquals(sounds(0 until 4), got.joined())
        assertEquals(1, got.segments.size)
    }

    // 녹화가 끊긴 파일은 머리말의 movi 크기가 0이거나 터무니없다. 크기를 믿지 않고 끝까지 읽는다.
    @Test fun extractAudio_ignoresTheDeclaredMoviSize() {
        for (declared in longArrayOf(0, 5_000, 0xFFFF_FFF0)) {
            val got = extract(avi(blocks(0 until 100), frames = 100, moviDeclared = declared))
            assertArrayEquals("movi 크기 $declared", sounds(0 until 100), got.joined())
        }
    }

    // 1GB가 넘는 AVI는 뒤가 RIFF 'AVIX' 덩어리로 이어진다(색인 idx1은 첫 덩어리 것만 있거나 아예 없다).
    @Test fun extractAudio_continuesIntoOpenDmlParts() {
        val first = avi(blocks(0 until 50), frames = 150, mainFrames = 50)
        val file = first + list("AVIX", list("movi", blocks(50 until 100)), id = "RIFF") +
            list("AVIX", list("movi", blocks(100 until 150)) + chunk("JUNK", ByteArray(10)), id = "RIFF")
        val got = extract(file)
        assertArrayEquals(sounds(0 until 150), got.joined())
        assertEquals(1, got.segments.size)
        assertTrue(got.notes.toString(), got.notes.none { it.contains("건너뛰") })
    }

    // 다운로드·복사가 끊겨 뒤가 없는 파일: 머리말은 더 길다고 적고 색인도 없다. 온전한 청크까지는 모두 꺼낸다.
    @Test fun extractAudio_cutOffFile_readsEveryWholeChunk_andSaysTheFileIsShort() {
        val whole = avi(blocks(0 until 100), frames = 100)
        val file = whole.copyOf(moviStart(whole) + 60 * blockSize + 200)
        val got = extract(file)
        assertArrayEquals(sounds(0 until 60), got.joined())
        assertEquals(1, got.segments.size)
        assertTrue(got.notes.toString(), got.notes.any { it.contains("머리말에 적힌 크기") && it.contains("작아요") })
    }

    @Test fun extractAudio_wholeFile_doesNotSayItIsShort() =
        assertTrue(extract(avi(blocks(0 until 100), frames = 100)).notes.none { it.contains("머리말에 적힌 크기") })

    // ---- 깨진 구간 ----

    // 덜 받은 조각이 0으로 채워진 파일: 그 뒤의 소리도 꺼내고, 영상 프레임 수로 구멍의 길이를 알아내 제자리에 놓는다.
    // 머리말의 전체 100프레임 가운데 70프레임만 있으니 구멍은 30프레임(1.2초)이다.
    @Test fun extractAudio_zeroFilledHole_continuesAfterIt_atTheRightTime() {
        val file = avi(blocks(0 until 100), frames = 100).zeroBlocks(40, 70)
        val got = extract(file)
        assertEquals(2, got.segments.size)
        assertArrayEquals(sounds(0 until 40), got.segments[0].file.readBytes())
        assertArrayEquals(sounds(70 until 100), got.segments[1].file.readBytes())
        assertEquals(0L, got.segments[0].startUs)
        assertNear(2_800_000, got.segments[1].startUs)
        assertTrue(got.notes.toString(), got.notes.any { it.contains("깨진 구간 1곳") && it.contains("건너뛰었어요") })
        assertTrue(got.notes.toString(), got.notes.any { it.contains("무음") && it.contains("0:00:01") })
    }

    // 구멍이 청크 가운데에서 시작하고 끝나도 된다. 머리가 지워진 청크는 버리고 다음 온전한 청크부터 잇는다.
    @Test fun extractAudio_holeThatCutsThroughChunks() {
        val file = avi(blocks(0 until 100), frames = 100).zeroBlocks(40, 70, shiftStart = 300, shiftEnd = 100)
        val got = extract(file)
        assertEquals(2, got.segments.size)
        val damaged = sound(40).also { it.fill(0, 292, 640) }
        assertArrayEquals(sounds(0 until 40) + damaged, got.segments[0].file.readBytes())
        assertArrayEquals(sounds(71 until 100), got.segments[1].file.readBytes())
        assertNear(2_840_000, got.segments[1].startUs)
    }

    @Test fun extractAudio_twoHoles_shareTheMissingFramesBySize() {
        val file = avi(blocks(0 until 100), frames = 100).zeroBlocks(20, 30).zeroBlocks(50, 70)
        val got = extract(file)
        assertEquals(3, got.segments.size)
        assertArrayEquals(sounds(0 until 20) + sounds(30 until 50) + sounds(70 until 100), got.joined())
        assertNear(1_200_000, got.segments[1].startUs)
        assertNear(2_800_000, got.segments[2].startUs)
        assertTrue(got.notes.toString(), got.notes.any { it.contains("깨진 구간 2곳") })
    }

    // 머리말에 전체 프레임 수가 없으면(끊긴 녹화) 구멍의 크기를 프레임 하나의 평균 크기로 나눠 어림한다.
    @Test fun extractAudio_hole_withoutFrameTotal_isSizedByAverageFrameBytes() {
        val file = avi(blocks(0 until 100), frames = 0).zeroBlocks(40, 70)
        val got = extract(file)
        assertEquals(2, got.segments.size)
        assertNear(2_800_000, got.segments[1].startUs)
    }

    // 머리말의 프레임 수가 구멍 크기와 동떨어지면(뒤가 잘린 파일 등) 믿지 않고 평균 크기로 어림한다.
    @Test fun extractAudio_hole_withImplausibleFrameTotal_isSizedByAverageFrameBytes() {
        val file = avi(blocks(0 until 100), frames = 5_000).zeroBlocks(40, 70)
        assertNear(2_800_000, extract(file).segments[1].startUs)
    }

    // 소리를 영상보다 0.48초 앞서 저장하는 파일(먹서의 preload)은 구멍 뒤에서도 그만큼 앞서 있다.
    @Test fun extractAudio_soundStoredAheadOfPicture_keepsItsLeadAfterAHole() {
        val lead = 12
        val head = (0 until lead).map { chunk("01wb", sound(it)) }.reduce(ByteArray::plus)
        val body = (0 until 100 - lead).map { chunk("01wb", sound(it + lead)) + chunk("00dc", picture(it)) }.reduce(ByteArray::plus)
        val tail = (100 - lead until 100).map { chunk("00dc", picture(it)) }.reduce(ByteArray::plus)
        val file = avi(head + body + tail, frames = 100)
        val s = moviStart(file) + head.size
        file.fill(0, s + 40 * blockSize, s + 70 * blockSize)
        val got = extract(file)
        assertEquals(2, got.segments.size)
        assertArrayEquals(sounds(0 until 40 + lead), got.segments[0].file.readBytes())
        assertArrayEquals(sounds(70 + lead until 100), got.segments[1].file.readBytes())
        assertNear((70 + lead) * 40_000L, got.segments[1].startUs)
    }

    // 뒤쪽이 통째로 0인 파일(미리 크기만 잡아 둔 다운로드): 어디까지 있었는지 알려 준다.
    @Test fun extractAudio_zeroFilledTail_saysWhereTheDataEnds() {
        val file = avi(blocks(0 until 100), frames = 6_000) + ByteArray(2 shl 20)
        val got = extract(file)
        assertArrayEquals(sounds(0 until 100), got.joined())
        assertTrue(got.notes.toString(), got.notes.any { it.contains("뒤로는 AVI 패킷이 없어요") && it.contains("0으로만") })
    }

    // 영상 스트림이 없으면 구멍의 길이를 알 길이 없다: 뒤 소리를 바로 이어 붙이고 그렇게 했다고 알린다.
    @Test fun extractAudio_hole_withoutVideo_appendsTheRest_andSaysSo() {
        val movi = (0 until 100).map { chunk("00wb", sound(it)) }.reduce(ByteArray::plus)
        val file = avi(movi, frames = 0, strls = listOf(audioStrl()))
        val s = moviStart(file)
        file.fill(0, s + 40 * 648, s + 70 * 648)
        val got = extract(file)
        assertEquals(0, got.stream)
        assertEquals(2, got.segments.size)
        assertNull(got.segments[1].startUs)
        assertArrayEquals(sounds(0 until 40) + sounds(70 until 100), got.joined())
        assertTrue(got.notes.toString(), got.notes.any { it.contains("이어 붙여") })
    }

    // ---- 소리 스트림 ----

    @Test fun extractAudio_soundThatStartsLate_beginsAtItsStartTime() {
        val file = avi(blocks(0 until 50), frames = 50, strls = listOf(videoStrl(50), audioStrl(start = 32_000)))
        assertEquals(2_000_000L, extract(file).segments.single().startUs)
    }

    @Test fun extractAudio_ac3() {
        val got = extract(avi(blocks(0 until 20), frames = 20, strls = listOf(videoStrl(20), audioStrl(0x2000))))
        assertEquals(AudioEs.AC3, got.audio)
        assertTrue(got.segments.single().file.name, got.segments.single().file.name.endsWith(".ac3"))
        assertArrayEquals(sounds(0 until 20), got.joined())
    }

    @Test fun extractAudio_picksTheFirstSoundStreamItCanDecode() {
        val movi = (0 until 20).map { chunk("01wb", ByteArray(100) { 0x99.toByte() }) + chunk("02wb", sound(it)) + chunk("00dc", picture(it)) }.reduce(ByteArray::plus)
        val got = extract(avi(movi, frames = 20, strls = listOf(videoStrl(20), audioStrl(0x161), audioStrl(0x55))))
        assertEquals(2, got.stream)
        assertArrayEquals(sounds(0 until 20), got.joined())
    }

    @Test fun extractAudio_unsupportedSoundFormat_explains_andLeavesNoFile() {
        val dir = tempDir()
        try {
            extract(avi(blocks(0 until 20), frames = 20, strls = listOf(videoStrl(20), audioStrl(0x161))), dir)
            fail("풀 수 없는 형식이면 실패해야 한다")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("AVI") && e.message!!.contains("WMA"))
        }
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun extractAudio_withoutSoundChunks_fails_andLeavesNoFile() {
        val dir = tempDir()
        val movi = (0 until 20).map { chunk("00dc", picture(it)) }.reduce(ByteArray::plus)
        try {
            extract(avi(movi, frames = 20), dir)
            fail("소리 청크가 없으면 실패해야 한다")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("AVI에서 소리 데이터를 꺼내지 못했어요"))
        }
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun extractAudio_notAnAvi_fails() {
        try {
            extract(ByteArray(5000) { (it * 31 + 7).toByte() })
            fail("AVI가 아니면 실패해야 한다")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("AVI"))
        }
    }

    @Test fun extractAudio_reportsProgress_andCancelDeletesPartialFile() {
        val file = avi(blocks(0 until 100), frames = 100)
        val progress = mutableListOf<Float>()
        Avi.extractAudio(ArrayByteReader(file), tempDir(), onProgress = { progress += it })
        assertEquals(1f, progress.last(), 0.0001f)
        assertTrue(progress.toString(), progress.zipWithNext().all { (a, b) -> a <= b })
        val dir = tempDir()
        try {
            Avi.extractAudio(ArrayByteReader(file), dir, checkActive = { throw CancellationException("취소") })
            fail("취소가 전달되어야 한다")
        } catch (_: CancellationException) {
        }
        assertEquals(0, dir.listFiles()!!.size)
    }
}
