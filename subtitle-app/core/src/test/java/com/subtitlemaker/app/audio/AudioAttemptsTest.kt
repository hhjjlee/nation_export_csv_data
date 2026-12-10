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

    // 실패 이유 전체를 보여 준다: 바깥 메시지가 "Asset loader error"처럼 뭉뚱그려 있어도,
    // 그 안에 든 진짜 원인(cause)까지 따라가서 함께 보여 준다.
    @Test fun allFail_showsCauseChain_notJustTopMessage() {
        val wrapped = IOException("Asset loader error", IOException("Asset loader error", IOException("seek failed: offset 9000000000")))
        val e = assertThrows(NoAudioTrackException::class.java) {
            runBlocking {
                AudioAttempts.firstUsable(listOf(AudioAttempt("Media3") { _, _ -> throw wrapped }), File(tmp.root, "1.pcm"))
            }
        }
        assertTrue(e.message!!, "Asset loader error" in e.message!!)
        assertTrue(e.message!!, "seek failed: offset 9000000000" in e.message!!)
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

    // 기본 디코더가 동영상 길이보다 훨씬 짧게(앞 몇 초만) 꺼내면 다음 방법으로 다시 꺼낸다.
    @Test fun truncatedResult_fallsBackToNextAttempt() = runTest {
        val expected = 10L * TARGET_RATE
        var secondCalled = false
        val pcm = AudioAttempts.firstUsable(
            listOf(
                AudioAttempt("기본") { write, _ -> write(samples(TARGET_RATE, 1)) },
                AudioAttempt("Media3") { write, _ -> secondCalled = true; write(samples(expected.toInt(), 2)) },
            ),
            File(tmp.root, "1.pcm"),
            expectedSamples = expected,
        )
        assertTrue(secondCalled)
        assertEquals(expected, pcm.sampleCount)
        assertEquals(2.toShort(), pcm.read(0, 1)[0])
    }

    // 거의 다(90% 이상) 꺼냈으면 그대로 쓴다(오디오가 영상보다 조금 짧은 파일도 흔하다).
    @Test fun nearlyComplete_isAccepted_withoutTryingNext() = runTest {
        var secondCalled = false
        val pcm = AudioAttempts.firstUsable(
            listOf(
                AudioAttempt("기본") { write, _ -> write(samples(TARGET_RATE * 19 / 2)) },
                AudioAttempt("Media3") { _, _ -> secondCalled = true },
            ),
            File(tmp.root, "1.pcm"),
            expectedSamples = 10L * TARGET_RATE,
        )
        assertFalse(secondCalled)
        assertEquals(TARGET_RATE * 19L / 2, pcm.sampleCount)
    }

    // 어느 방법도 끝까지 못 꺼내면 가장 길게 꺼낸 결과를 쓴다(없는 것보다 낫다). 임시 파일은 남기지 않는다.
    @Test fun noCompleteResult_keepsLongest() = runTest {
        val out = File(tmp.root, "1.pcm")
        val pcm = AudioAttempts.firstUsable(
            listOf(
                AudioAttempt("기본") { write, _ -> write(samples(TARGET_RATE, 1)) },
                AudioAttempt("Media3") { write, _ -> write(samples(3 * TARGET_RATE, 2)) },
                AudioAttempt("셋째") { write, _ -> write(samples(2 * TARGET_RATE, 3)) },
            ),
            out,
            expectedSamples = 10L * TARGET_RATE,
        )
        assertEquals(3L * TARGET_RATE, pcm.sampleCount)
        assertEquals(2.toShort(), pcm.read(0, 1)[0])
        assertEquals(listOf("1.pcm"), tmp.root.list()!!.toList())
    }

    // 손상된 파일은 기본 분석기가 오디오 트랙 길이를 짧게(또는 0으로) 읽기도 한다.
    // 그럴 때도 플레이어(Media3)가 읽은 더 긴 길이가 함께 주어지면 그 값을 쓴다.
    @Test fun expectedSamples_prefersLongerSource_whenFrameworkTrackIsWrong() {
        val frameworkTrackUs = 6_000_000L // 손상된 파일이 잘못 보고한 오디오 트랙 길이(6초)
        val playerContainerUs = 602_000_000L // ExoPlayer가 읽은 실제 재생 길이(602초)
        assertEquals(602L * TARGET_RATE, AudioAttempts.expectedSamples(listOf(frameworkTrackUs, playerContainerUs)))
    }

    // 동영상의 트랙 길이(마이크로초) 중 가장 긴 것을 기대 길이로 쓴다.
    @Test fun expectedSamples_fromLongestTrack() {
        assertEquals(602L * TARGET_RATE, AudioAttempts.expectedSamples(listOf(601_500_000L, 602_000_000L, 0L)))
        assertEquals(null, AudioAttempts.expectedSamples(emptyList()))
        assertEquals(null, AudioAttempts.expectedSamples(listOf(0L, -1L)))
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

    // 어떤 방법으로 꺼냈는지와 방법별 메모를 남긴다(편집 화면 경고와 원인 진단에 쓴다).
    @Test fun picked_reportsMethodAndNotes_andWhetherComplete() = runTest {
        var pick: AudioPick? = null
        AudioAttempts.firstUsable(
            listOf(
                AudioAttempt("기본") { write, _ -> write(samples(TARGET_RATE, 1)) },
                AudioAttempt("TS 직접 분리") { write, _ -> write(samples(3 * TARGET_RATE, 2)) },
            ),
            File(tmp.root, "1.pcm"),
            notes = listOf("찾은 트랙: 없음"),
            expectedSamples = 10L * TARGET_RATE,
            onPicked = { pick = it },
        )
        val p = pick!!
        assertEquals("TS 직접 분리", p.method)
        assertEquals(3L * TARGET_RATE, p.samples)
        assertEquals(10L * TARGET_RATE, p.expectedSamples)
        assertFalse(p.complete)
        assertTrue(p.notes.toString(), p.notes.contains("찾은 트랙: 없음"))
        assertTrue(p.notes.toString(), p.notes.any { it.startsWith("기본: 소리 1.0초 / 동영상 10.0초") })

        AudioAttempts.firstUsable(
            listOf(AudioAttempt("기본") { write, _ -> write(samples(10 * TARGET_RATE)) }),
            File(tmp.root, "2.pcm"),
            expectedSamples = 10L * TARGET_RATE,
            onPicked = { pick = it },
        )
        assertTrue(pick!!.complete)
        assertEquals("기본", pick!!.method)
    }

    // 동영상 길이를 아무도 모를 때: 파일 크기로 "적어도 이만큼은 길다"를 잡는다(초당 25MB보다 큰 동영상은 없다고 본다).
    // 1.5GB 파일에서 소리가 12초만 나왔다면 잘린 것이다.
    @Test fun samplesForFileSize_isAConservativeLowerBound() {
        assertEquals(60L * TARGET_RATE, AudioAttempts.samplesForFileSize(1_500_000_000L))
        assertEquals(0L, AudioAttempts.samplesForFileSize(0L))
    }
}
