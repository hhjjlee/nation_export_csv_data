package com.subtitlemaker.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechActivityTest {
    /** (길이 ms, 레벨)을 이어 붙인 소리 크기. */
    private fun envelope(vararg parts: Pair<Int, Int>): SpeechEnvelope {
        val levels = ArrayList<Byte>()
        parts.forEach { (ms, level) -> repeat(ms / 20) { levels += level.toByte() } }
        return SpeechEnvelope.fromBytes(levels.toByteArray())
    }

    private fun frames(vararg parts: Pair<Int, Boolean>): SpeechActivity {
        val s = ArrayList<Boolean>()
        parts.forEach { (ms, on) -> repeat(ms / 20) { s += on } }
        return SpeechActivity(s.toBooleanArray())
    }

    @Test fun steadySound_hasNoSpeech() {
        val a = SpeechActivity.detect(envelope(60_000 to 50))
        assertEquals(0, a.speechMs)
        assertTrue(a.onsetsMs.isEmpty())
    }

    @Test fun loudStretchesOverAQuietFloor_areSpeech() {
        val a = SpeechActivity.detect(envelope(5_000 to 40, 2_000 to 110, 6_000 to 40, 3_000 to 100, 4_000 to 40))
        assertEquals(listOf(5_000L, 13_000L), a.onsetsMs.toList())
        assertEquals(2_000, a.coveredMs(5_000, 7_000))
        assertEquals(0, a.coveredMs(7_000, 13_000))
        assertEquals(5_000, a.speechMs)
    }

    @Test fun pausesUpToTwoHundredMs_areBridged() {
        val a = SpeechActivity.detect(envelope(4_000 to 40, 1_000 to 110, 200 to 40, 1_000 to 110, 4_000 to 40))
        assertEquals(listOf(4_000L), a.onsetsMs.toList())
        assertEquals(2_200, a.speechMs)
    }

    @Test fun longerPauses_splitTheSpeech() {
        val a = SpeechActivity.detect(envelope(4_000 to 40, 1_000 to 110, 400 to 40, 1_000 to 110, 4_000 to 40))
        assertEquals(listOf(4_000L, 5_400L), a.onsetsMs.toList())
    }

    @Test fun blipsUnderHundredMs_areDropped() {
        val a = SpeechActivity.detect(envelope(4_000 to 40, 80 to 110, 4_000 to 40, 1_000 to 110, 4_000 to 40))
        assertEquals(listOf(8_080L), a.onsetsMs.toList())
    }

    @Test fun followsTheNoiseFloorAsItChanges() {
        // 앞 1분은 조용한 곳(바닥 30, 말 90), 뒤 1분은 시끄러운 곳(바닥 100, 말 150).
        val quiet = arrayOf(20_000 to 30, 3_000 to 90, 37_000 to 30)
        val noisy = arrayOf(20_000 to 100, 3_000 to 150, 37_000 to 100)
        val a = SpeechActivity.detect(envelope(*quiet, *noisy))
        assertEquals(listOf(20_000L, 80_000L), a.onsetsMs.toList())
        assertEquals(6_000, a.speechMs)
    }

    @Test fun coveredMs_countsOnlySpeechInsideTheRange() {
        val a = frames(1_000 to false, 2_000 to true, 1_000 to false)
        assertEquals(2_000, a.coveredMs(0, 4_000))
        assertEquals(500, a.coveredMs(500, 1_500))
        assertEquals(1_000, a.coveredMs(2_000, 9_000))
        assertEquals(0, a.coveredMs(3_000, 4_000))
    }

    @Test fun coveredMs_outsideTheRecording_isZero() {
        val a = frames(1_000 to true)
        assertEquals(0, a.coveredMs(-5_000, -1_000))
        assertEquals(0, a.coveredMs(2_000, 3_000))
        assertEquals(1_000, a.coveredMs(-500, 5_000))
        assertEquals(0, a.coveredMs(800, 300))
    }

    @Test fun onsets_areWhereSpeechStarts() {
        val a = frames(1_000 to true, 500 to false, 1_000 to true, 500 to false)
        assertEquals(listOf(0L, 1_500L), a.onsetsMs.toList())
        assertEquals(0L, a.onsetAtOrBefore(1_499))
        assertEquals(1_500L, a.onsetAtOrBefore(1_500))
        assertNull(a.onsetAtOrBefore(-1))
        assertEquals(1_500L, a.onsetAfter(0))
        assertNull(a.onsetAfter(1_500))
    }

    @Test fun isSpeechAt_readsTheFrame() {
        val a = frames(1_000 to false, 1_000 to true)
        assertFalse(a.isSpeechAt(999))
        assertTrue(a.isSpeechAt(1_000))
        assertTrue(a.isSpeechAt(1_999))
        assertFalse(a.isSpeechAt(2_000))
        assertFalse(a.isSpeechAt(-20))
    }

    @Test fun onsetScore_fallsOffWithDistance() {
        val a = frames(1_000 to false, 1_000 to true)
        assertEquals(1.0, a.onsetScore(1_000, 400), 1e-9)
        assertEquals(0.5, a.onsetScore(800, 400), 1e-9)
        assertEquals(0.5, a.onsetScore(1_200, 400), 1e-9)
        assertEquals(0.0, a.onsetScore(1_400, 400), 1e-9)
        assertEquals(0.0, frames(1_000 to false).onsetScore(500, 400), 1e-9)
    }
}
