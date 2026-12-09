package com.subtitlemaker.app.audio

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PcmCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun pcm(samples: Int) = File(tmp.root, "1.pcm").apply { writeBytes(ByteArray(samples * 2)) }

    // 예전 버전이 만든 PCM(검증 표시 없음)은 길이가 충분해 보여도 다시 꺼낸다: 앞부분만 잘린 소리일 수 있다.
    @Test fun oldPcmWithoutMark_isNotReused() = assertFalse(PcmCache.isValid(pcm(10 * TARGET_RATE)))

    @Test fun markedPcm_isReused() {
        val f = pcm(10 * TARGET_RATE)
        PcmCache.markComplete(f)
        assertTrue(PcmCache.isValid(f))
    }

    @Test fun markedButTiny_isNotReused() {
        val f = pcm(10)
        PcmCache.markComplete(f)
        assertFalse(PcmCache.isValid(f))
    }

    @Test fun clear_removesPcmAndMark() {
        val f = pcm(10 * TARGET_RATE)
        PcmCache.markComplete(f)
        PcmCache.clear(f)
        assertFalse(f.exists())
        assertFalse(PcmCache.isValid(f))
        assertTrue(tmp.root.list()!!.isEmpty())
    }
}
