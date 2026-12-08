package com.subtitlemaker.app.audio

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioAttemptsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun samples(n: Int, v: Short = 7) = ShortArray(n) { v }

    // 첫 방법(안드로이드 기본 디코더)이 소리를 거의 못 꺼내면 다음 방법으로 넘어가 그 결과를 저장한다.
    @Test fun tooShort_fallsBackToNextAttempt() = runTest {
        val out = File(tmp.root, "1.pcm")
        val pcm = AudioAttempts.firstUsable(
            listOf(
                AudioAttempt("기본") { write, _ -> write(samples(100, 1)) },
                AudioAttempt("Media3") { write, _ -> write(samples(1000, 2)); write(samples(1000, 2)) },
            ),
            out,
        )
        assertEquals(out, pcm.file)
        assertEquals(2000L, pcm.sampleCount)
        assertEquals(2.toShort(), pcm.read(0, 1)[0])
    }

    @Test fun failingAttempt_fallsBackToNextAttempt() = runTest {
        val pcm = AudioAttempts.firstUsable(
            listOf(
                AudioAttempt("기본") { _, _ -> throw IOException("지원하지 않는 오디오 형식입니다: audio/x") },
                AudioAttempt("Media3") { write, _ -> write(samples(AudioAttempts.MIN_SAMPLES)) },
            ),
            File(tmp.root, "1.pcm"),
        )
        assertEquals(AudioAttempts.MIN_SAMPLES.toLong(), pcm.sampleCount)
    }

    // 모두 실패하면 '소리 없음'으로 끝내되, 무엇을 찾았고 방법마다 왜 실패했는지 남긴다.
    @Test fun allFail_throwsNoAudio_withEveryReason() {
        val out = File(tmp.root, "1.pcm")
        val e = assertThrows(NoAudioTrackException::class.java) {
            runBlocking {
                AudioAttempts.firstUsable(
                    listOf(
                        AudioAttempt("기본 디코더(audio/mp4a-latm)") { write, _ -> write(samples(10)) },
                        AudioAttempt("Media3") { _, _ -> throw IOException("boom") },
                    ),
                    out,
                    notes = listOf("트랙: video/avc, audio/mp4a-latm"),
                )
            }
        }
        val m = e.message!!
        assertTrue(m, "트랙: video/avc, audio/mp4a-latm" in m)
        assertTrue(m, "기본 디코더(audio/mp4a-latm): 소리 0.0초" in m)
        assertTrue(m, "Media3: boom" in m)
        assertFalse(out.exists())
        assertEquals(emptyList<String>(), tmp.root.list()!!.toList())
    }

    @Test fun cancellation_stopsWithoutTryingNext() {
        var secondCalled = false
        assertThrows(CancellationException::class.java) {
            runBlocking {
                AudioAttempts.firstUsable(
                    listOf(
                        AudioAttempt("기본") { _, _ -> throw CancellationException("stop") },
                        AudioAttempt("Media3") { _, _ -> secondCalled = true },
                    ),
                    File(tmp.root, "1.pcm"),
                )
            }
        }
        assertFalse(secondCalled)
    }

    // 예전 버전이 남긴 너무 짧은 PCM은 다시 쓰지 않는다(다시 시도해도 같은 오류가 되풀이되지 않게).
    @Test fun isUsable_rejectsTinyCache() {
        val f = tmp.newFile()
        f.writeBytes(ByteArray(100))
        assertFalse(AudioAttempts.isUsable(f))
        f.writeBytes(ByteArray(AudioAttempts.MIN_SAMPLES * 2))
        assertTrue(AudioAttempts.isUsable(f))
        assertFalse(AudioAttempts.isUsable(File(tmp.root, "none")))
    }
}
