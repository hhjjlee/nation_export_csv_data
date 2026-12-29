package com.subtitlemaker.app.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PcmFileTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun pcmFile_readsRange() {
        val f = tmp.newFile()
        f.writeBytes(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort(1).putShort(2).putShort(3).putShort(4).array())
        val p = PcmFile(f)
        assertEquals(4L, p.sampleCount)
        assertArrayEquals(shortArrayOf(2, 3), p.read(1, 2))
        assertArrayEquals(shortArrayOf(4), p.read(3, 10))
    }

    @Test fun pcmWriter_appendsLittleEndian() {
        val f = tmp.newFile()
        PcmFile.writer(f).use { it.write(shortArrayOf(-2, 300)) }
        assertArrayEquals(shortArrayOf(-2, 300), PcmFile(f).read(0, 2))
    }
}
