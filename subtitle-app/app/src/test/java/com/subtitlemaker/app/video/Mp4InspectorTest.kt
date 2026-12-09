package com.subtitlemaker.app.video

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 실제로 안드로이드 기본 분석기와 Media3가 "Loading finished before preparation is complete"(트랙 0개)를 내는
 * MP4 구조들(크기 0 mdat 뒤 moov, 0으로 채워진 꼬리, moov 없음, 저장이 끊긴 파일)과 그 밖의 손상을 판정한다.
 */
class Mp4InspectorTest {
    private fun ascii(s: String) = s.toByteArray(Charsets.US_ASCII)
    private fun u32(v: Long) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun u64(v: Long) = u32(v ushr 32) + u32(v and 0xFFFFFFFFL)
    private fun box(type: String, payload: ByteArray = ByteArray(0)) = u32(8L + payload.size) + ascii(type) + payload
    private val ftyp = box("ftyp", ascii("isom") + u32(512) + ascii("isomiso2avc1mp41"))
    private val free = box("free")
    private val moov = box("moov", box("mvhd", ByteArray(100)) + box("trak", box("tkhd", ByteArray(84)) + box("mdia", ByteArray(40))))

    /** 0이 아닌 미디어 데이터. 같은 바이트가 이어지지 않아 "moov" 글자가 우연히 생기지 않는다. */
    private fun mdat(n: Int) = box("mdat", ByteArray(n) { (it * 31 + 7).toByte() })

    private fun inspect(bytes: ByteArray) = Mp4Inspector.inspect(ArrayByteReader(bytes), tailScan = SCAN, headScan = SCAN)

    private fun patched(bytes: ByteArray, patches: List<Mp4Patch>) = bytes.copyOf().also { b ->
        patches.forEach { p -> p.bytes.copyInto(b, p.position.toInt()) }
    }

    // ftyp(32) + free(8) + mdat(8 + 5000) + moov
    private val mdatOffset = 40L
    private val moovOffset = 40L + 8 + 5000
    private val normal = ftyp + free + mdat(5000) + moov

    private fun withMdatSize(size: Long) = normal.copyOf().also { u32(size).copyInto(it, mdatOffset.toInt()) }

    @Test fun moovAtEnd_isOk() {
        val r = inspect(normal)
        assertEquals(Mp4Verdict.Ok, r.verdict)
        assertEquals(listOf("ftyp", "free", "mdat", "moov"), r.boxes.map { it.type })
        assertEquals(Mp4Stop.ReachedMoov, r.stop)
    }

    @Test fun moovFirst_isOk() = assertEquals(Mp4Verdict.Ok, inspect(ftyp + moov + mdat(3000)).verdict)

    @Test fun notMp4_isLeftAlone() {
        val mkv = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0x9F.toByte(), 0x42, 0x86.toByte(), 0x81.toByte()) + ByteArray(200) { 1 }
        assertEquals(Mp4Verdict.NotMp4, inspect(mkv).verdict)
        assertEquals(Mp4Verdict.NotMp4, inspect(ByteArray(0)).verdict)
    }

    @Test fun truncatedInsideMdat_hasNoMoov_andSaysCut() {
        val r = inspect(normal.copyOf(3000))
        assertEquals(Mp4Verdict.NoMoov, r.verdict)
        assertTrue(r.stop is Mp4Stop.PastEnd)
        assertTrue(r.describe(), r.describe().contains("잘렸"))
    }

    /** 저장 프로그램이 mdat 크기를 0("파일 끝까지")으로 남기고 뒤에 moov를 붙인 파일: 크기만 바로잡으면 된다. */
    @Test fun mdatSizeZero_moovAfter_isRepairable_andRepairedFileIsOk() {
        val broken = withMdatSize(0)
        val r = inspect(broken)
        val v = r.verdict as Mp4Verdict.Repairable
        assertEquals(moovOffset, v.moovOffset)
        assertEquals(listOf(Mp4Patch(mdatOffset, u32(moovOffset - mdatOffset))), v.patches)
        assertEquals(Mp4Verdict.Ok, inspect(patched(broken, v.patches)).verdict)
    }

    /** 다 받지 못한(미리 자리만 잡아 둔) 다운로드: moov 자리가 0으로 비어 있다. */
    @Test fun zeroFilledTail_hasNoMoov_andReportsWhereZerosStart() {
        val broken = normal.copyOf().also { it.fill(0, moovOffset.toInt(), it.size) }
        val r = inspect(broken)
        assertEquals(Mp4Verdict.NoMoov, r.verdict)
        assertEquals(Mp4Stop.Zeros(moovOffset), r.stop)
        assertEquals(moovOffset, r.zeroTailFrom)
        assertEquals(r.describe(), 1, Regex("0으로").findAll(r.describe()).count())
    }

    @Test fun noMoovAtAll_hasNoMoov() {
        val r = inspect(ftyp + free + mdat(5000))
        assertEquals(Mp4Verdict.NoMoov, r.verdict)
        assertEquals(Mp4Stop.EndOfFile, r.stop)
        assertTrue(r.describe(), r.describe().contains("moov"))
    }

    /** 녹화·변환이 끝나기 전에 멈춘 파일: mdat 크기가 0이고 moov가 없다. */
    @Test fun unfinishedRecording_hasNoMoov() {
        val bytes = (ftyp + free + mdat(5000)).also { u32(0).copyInto(it, mdatOffset.toInt()) }
        val r = inspect(bytes)
        assertEquals(Mp4Verdict.NoMoov, r.verdict)
        assertTrue(r.stop is Mp4Stop.ExtendsToEnd)
    }

    @Test fun mdatSizeTooSmall_landsInData_isRepairable() {
        val broken = withMdatSize(5000L - 1000).also { b -> ByteArray(8) { 0xFF.toByte() }.copyInto(b, (mdatOffset + 5000 - 1000).toInt()) }
        val r = inspect(broken)
        assertEquals(Mp4Stop.Garbage(mdatOffset + 5000 - 1000), r.stop)
        val v = r.verdict as Mp4Verdict.Repairable
        assertEquals(Mp4Verdict.Ok, inspect(patched(broken, v.patches)).verdict)
    }

    @Test fun mdatSizeTooBig_isRepairable() {
        val broken = withMdatSize(9_000_000)
        val r = inspect(broken)
        assertTrue(r.stop is Mp4Stop.PastEnd)
        val v = r.verdict as Mp4Verdict.Repairable
        assertEquals(Mp4Verdict.Ok, inspect(patched(broken, v.patches)).verdict)
        // moov가 멀쩡히 있으니 "잘렸다"가 아니라 크기 칸 오류다.
        assertTrue(r.describe(), !r.describe().contains("잘렸") && r.describe().contains("고칠 수 있"))
    }

    @Test fun truncatedInsideMoov_hasNoMoov() {
        val r = inspect(normal.copyOf(normal.size - 30))
        assertEquals(Mp4Verdict.NoMoov, r.verdict)
        assertTrue(r.describe(), r.describe().contains("잘렸") && !r.describe().contains("없어요"))
    }

    // 4GB가 넘는 파일: mdat 머리를 64비트 크기로 바꿔야 한다. 바로 앞 8바이트 free 자리를 쓴다(ffmpeg가 남기는 모양).
    private val big = 6L shl 30
    private val bigMoovOffset = big - moov.size
    private fun bigFile(vararg head: Pair<Long, ByteArray>) =
        SparseByteReader(big, mapOf(*head) + (bigMoovOffset to moov))

    @Test fun over4GB_mdatSizeZero_withFree8_isRepairedWith64bitHeader() {
        val r = Mp4Inspector.inspect(bigFile(0L to ftyp, 32L to free, 40L to (u32(0) + ascii("mdat"))), tailScan = SCAN, headScan = SCAN)
        val v = r.verdict as Mp4Verdict.Repairable
        assertEquals(listOf(Mp4Patch(32, u32(1) + ascii("mdat") + u64(bigMoovOffset - 32))), v.patches)
        val fixed = Mp4Inspector.inspect(PatchedByteReader(bigFile(0L to ftyp, 32L to free, 40L to (u32(0) + ascii("mdat"))), v.patches), SCAN, SCAN)
        assertEquals(Mp4Verdict.Ok, fixed.verdict)
    }

    @Test fun over4GB_withLargerFree_shrinksFreeBy8() {
        val free64 = box("free", ByteArray(56))
        val reader = bigFile(0L to ftyp, 32L to free64, 96L to (u32(0) + ascii("mdat")))
        val v = Mp4Inspector.inspect(reader, SCAN, SCAN).verdict as Mp4Verdict.Repairable
        assertEquals(listOf(Mp4Patch(32, u32(56)), Mp4Patch(88, u32(1) + ascii("mdat") + u64(bigMoovOffset - 88))), v.patches)
        assertEquals(Mp4Verdict.Ok, Mp4Inspector.inspect(PatchedByteReader(reader, v.patches), SCAN, SCAN).verdict)
    }

    @Test fun over4GB_withoutRoomForBigHeader_isUnreachable() {
        val r = Mp4Inspector.inspect(bigFile(0L to ftyp, 32L to (u32(0) + ascii("mdat"))), SCAN, SCAN)
        assertEquals(Mp4Verdict.Unreachable(bigMoovOffset), r.verdict)
    }

    @Test fun over4GB_largesizeMdat_patches64bitField() {
        val reader = bigFile(0L to ftyp, 32L to (u32(1) + ascii("mdat") + u64(0)))
        val v = Mp4Inspector.inspect(reader, SCAN, SCAN).verdict as Mp4Verdict.Repairable
        assertEquals(listOf(Mp4Patch(40, u64(bigMoovOffset - 32))), v.patches)
    }

    @Test fun zeroPercent_countsEmptyBlocks() {
        val data = ByteArray(400_000) { (it * 31 + 7).toByte() }.also { it.fill(0, 0, 200_000) }
        val r = inspect(ftyp + moov + box("mdat", data))
        assertEquals(Mp4Verdict.Ok, r.verdict)
        assertTrue("zeroPercent=${r.zeroPercent}", r.zeroPercent in 40..60)
        assertTrue(r.describe(), r.describe().contains("비어"))
        assertEquals(0, inspect(normal).zeroPercent)
    }

    @Test fun describe_namesBoxesAndSizes() {
        val d = inspect(normal).describe()
        assertTrue(d, d.contains("ftyp") && d.contains("mdat") && d.contains("moov"))
        assertNull(inspect(normal).zeroTailFrom)
    }

    @Test fun repair_writesPatchesIntoFile() {
        val f = File.createTempFile("mp4", ".mp4").apply { deleteOnExit(); writeBytes(withMdatSize(0)) }
        val r = ChannelByteReader.open(f).use { Mp4Inspector.inspect(it, SCAN, SCAN) }
        Mp4Repair.apply(f, (r.verdict as Mp4Verdict.Repairable).patches)
        // 크기 칸만 바로잡으면 원래 파일과 똑같아진다.
        assertArrayEquals(normal, f.readBytes())
    }

    @Test fun fixInPlace_repairsCopy_andReportsOk() {
        val f = File.createTempFile("copy", ".mp4").apply { deleteOnExit(); writeBytes(withMdatSize(0)) }
        val r = Mp4Repair.fixInPlace(f, SCAN, SCAN)
        assertEquals(Mp4Verdict.Ok, r.verdict)
        assertArrayEquals(normal, f.readBytes())
    }

    @Test fun fixInPlace_leavesFileWithoutMoovUntouched() {
        val bytes = ftyp + free + mdat(5000)
        val f = File.createTempFile("copy", ".mp4").apply { deleteOnExit(); writeBytes(bytes) }
        assertEquals(Mp4Verdict.NoMoov, Mp4Repair.fixInPlace(f, SCAN, SCAN).verdict)
        assertArrayEquals(bytes, f.readBytes())
    }

    @Test fun channelReader_readsFileAt() {
        val f = File.createTempFile("bytes", ".bin").apply { deleteOnExit(); writeBytes(ByteArray(100) { it.toByte() }) }
        ChannelByteReader.open(f).use { r ->
            assertEquals(100L, r.size)
            val buf = ByteArray(10)
            assertEquals(10, r.readAt(90, buf, 0, 10))
            assertEquals(90.toByte(), buf[0])
            assertEquals(0, r.readAt(100, buf, 0, 10).coerceAtLeast(0))
        }
    }

    private companion object {
        const val SCAN = 1L shl 20
    }
}

/** 큰 파일을 흉내 낸다: 지정한 위치에만 바이트가 있고 나머지는 0이다. */
class SparseByteReader(override val size: Long, private val parts: Map<Long, ByteArray>) : ByteReader {
    override fun readAt(position: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (position >= size) return -1
        val n = minOf(len.toLong(), size - position).toInt()
        buf.fill(0, off, off + n)
        for ((at, bytes) in parts) {
            val from = maxOf(at, position)
            val to = minOf(at + bytes.size, position + n)
            for (p in from until to) buf[off + (p - position).toInt()] = bytes[(p - at).toInt()]
        }
        return n
    }
}
