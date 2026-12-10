package com.subtitlemaker.app.sync

import com.subtitlemaker.app.model.Segment
import java.util.Random
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleSyncTest {
    /** 말소리가 [truth]에 있는 가상의 동영상. 시각은 모두 20ms 칸에 맞춘다. */
    private class Scene(seed: Long, lines: Int, private val minGapMs: Int = 400, private val maxGapMs: Int = 4000) {
        private val rnd = Random(seed)
        val truth = ArrayList<Pair<Long, Long>>()

        init {
            var t = 2000L
            repeat(lines) {
                val length = grid(600L + rnd.nextInt(3400))
                truth += t to t + length
                t += length + grid(minGapMs.toLong() + rnd.nextInt(maxGapMs - minGapMs))
            }
        }

        val totalMs: Long get() = truth.last().second + 6000

        fun speech(extra: List<Pair<Long, Long>> = emptyList()): SpeechActivity {
            val s = BooleanArray((totalMs / 20).toInt())
            (truth + extra).forEach { (a, b) -> for (f in (a / 20).toInt() until minOf(s.size, (b / 20).toInt())) s[f] = true }
            return SpeechActivity(s)
        }

        /** 잘 맞춘 자막(말이 시작하기 40ms 전에 뜬다)에 줄마다 [error]만큼 시간 오차를 준 것. */
        fun lines(error: (Int) -> Long = { 0 }): List<Segment> = truth.mapIndexed { i, (a, b) ->
            val e = error(i)
            Segment(i, maxOf(0, a - 40 + e), maxOf(1, b + e), "line $i", "줄 $i")
        }

        fun jitter(maxMs: Int): (Int) -> Long {
            val r = Random(99)
            val errors = LongArray(truth.size) { grid((r.nextInt(2 * maxMs + 1) - maxMs).toLong()) }
            return { errors[it] }
        }

        /** 말이 시작하기 40ms 전에서 얼마나 벗어났는지(줄 번호순). */
        fun startErrors(result: List<Segment>): List<Long> = result.sortedBy { it.index }.mapIndexed { i, s -> abs(s.startMs - (truth[i].first - 40)) }

        companion object {
            fun grid(ms: Long) = Math.floorDiv(ms, 20L) * 20
        }
    }

    @Test fun constantDelay_isRemoved() {
        val scene = Scene(1, lines = 40)
        val r = SubtitleSync.align(scene.lines { 1300 }, scene.speech())
        assertTrue("${scene.startErrors(r.segments)}", scene.startErrors(r.segments).all { it <= 100 })
    }

    @Test fun subtitlesThatComeTooEarly_arePushedBack() {
        val scene = Scene(2, lines = 40)
        val r = SubtitleSync.align(scene.lines { -3600 }, scene.speech())
        // 앞으로 3.6초 당겨진 자막은 맨 앞 몇 줄이 0초에 눌려 있었다: 그 줄들만 빼고 본다.
        val errors = scene.startErrors(r.segments).drop(2)
        assertTrue("$errors", errors.count { it <= 100 } >= errors.size * 9 / 10)
    }

    @Test fun reportsHowMuchItMoved() {
        val scene = Scene(1, lines = 40)
        val r = SubtitleSync.align(scene.lines { 1300 }, scene.speech())
        assertEquals(40, r.changed)
        assertEquals(1300, r.averageMs)
        assertEquals(1300, r.maxMs)
    }

    @Test fun wellTimedSubtitles_comeBackUntouched() {
        val scene = Scene(3, lines = 40)
        val input = scene.lines()
        val r = SubtitleSync.align(input, scene.speech())
        assertEquals(0, r.changed)
        assertSame(input, r.segments)
    }

    @Test fun jitteryStarts_snapToWhereSpeechBegins() {
        val scene = Scene(4, lines = 40)
        val input = scene.lines(scene.jitter(300))
        val before = scene.startErrors(input).count { it <= 100 }
        val r = SubtitleSync.align(input, scene.speech())
        val after = scene.startErrors(r.segments).count { it <= 100 }
        assertTrue("before $before after $after", before <= 20 && after >= 36)
    }

    @Test fun laterPartThatDrifted_isFixedWithoutTouchingTheRest() {
        val scene = Scene(5, lines = 60)
        val r = SubtitleSync.align(scene.lines { if (it >= 30) 1500 else 0 }, scene.speech())
        val errors = scene.startErrors(r.segments)
        assertTrue("early ${errors.take(30)}", errors.take(30).count { it <= 100 } >= 27)
        assertTrue("late ${errors.drop(30)}", errors.drop(30).count { it <= 100 } >= 24)
    }

    @Test fun silentVideo_changesNothing() {
        val scene = Scene(6, lines = 30)
        val input = scene.lines { 1300 }
        val r = SubtitleSync.align(input, SpeechActivity(BooleanArray((scene.totalMs / 20).toInt())))
        assertEquals(0, r.changed)
        assertSame(input, r.segments)
    }

    @Test fun soundEverywhere_changesNothing() {
        val scene = Scene(7, lines = 30)
        val input = scene.lines { 1300 }
        val r = SubtitleSync.align(input, SpeechActivity(BooleanArray((scene.totalMs / 20).toInt()) { true }))
        assertEquals(0, r.changed)
        assertSame(input, r.segments)
    }

    @Test fun aFewLines_areNotEnoughEvidenceForABigMove() {
        // 2초 말하고 3초 쉬기를 세 번. 자막은 1.3초 늦다.
        val speech = BooleanArray(1000) { f -> (f * 20L - 2000).let { it >= 0 && it % 5000 < 2000 } }
        val input = List(3) { Segment(it, 2000L + it * 5000 + 1300, 4000L + it * 5000 + 1300, "s$it") }
        val r = SubtitleSync.align(input, SpeechActivity(speech))
        assertEquals(0, r.changed)
    }

    @Test fun soundsThatAreNotSpeech_doNotDragWellTimedLinesFar() {
        val scene = Scene(8, lines = 40)
        val rnd = Random(8)
        val noise = List(12) { Scene.grid(rnd.nextInt(scene.totalMs.toInt() - 6000).toLong()).let { it to it + Scene.grid(1500L + rnd.nextInt(3500)) } }
        val r = SubtitleSync.align(scene.lines(), scene.speech(noise))
        assertTrue("${scene.startErrors(r.segments)}", scene.startErrors(r.segments).all { it <= 600 })
    }

    @Test fun keepsTextAndNumbering() {
        val scene = Scene(1, lines = 40)
        val input = scene.lines { 1300 }
        val r = SubtitleSync.align(input, scene.speech())
        assertEquals(input.map { Triple(it.index, it.source, it.korean) }, r.segments.map { Triple(it.index, it.source, it.korean) })
    }

    @Test fun keepsEachLineOnScreenForTheSameTime() {
        val scene = Scene(1, lines = 40)
        val input = scene.lines { 1300 }
        val r = SubtitleSync.align(input, scene.speech())
        assertEquals(input.map { it.endMs - it.startMs }, r.segments.map { it.endMs - it.startMs })
    }

    @Test fun keepsTheOrderItWasGiven() {
        val scene = Scene(1, lines = 40)
        val input = scene.lines { 1300 }.shuffled(Random(3))
        val r = SubtitleSync.align(input, scene.speech())
        assertEquals(input.map { it.index }, r.segments.map { it.index })
        assertTrue(scene.startErrors(r.segments).all { it <= 100 })
    }

    @Test fun neverGoesBelowZeroOrOutOfOrder() {
        val scene = Scene(9, lines = 40)
        // 맨 앞에, 맞는 말소리가 없는 줄이 하나 더 있다: 전체를 1.3초 당기면 0초 아래로 내려갈 줄이다.
        val input = listOf(Segment(0, 200, 900, "ghost")) + scene.lines { 1300 }.map { it.copy(index = it.index + 1) }
        val r = SubtitleSync.align(input, scene.speech())
        val starts = r.segments.map { it.startMs }
        assertTrue(starts.all { it >= 0 })
        assertEquals(starts.sorted(), starts)
        assertEquals(starts.size, starts.distinct().size)
        assertTrue(r.segments.all { it.endMs > it.startMs })
    }

    @Test fun linesThatDidNotOverlap_stillDoNot() {
        val scene = Scene(10, lines = 50, minGapMs = 60, maxGapMs = 400)
        val input = scene.lines(scene.jitter(200)).let { raw ->
            // 받아쓰기 결과처럼 겹치지 않게 다듬어 둔다.
            raw.mapIndexed { i, s -> if (i + 1 < raw.size && s.endMs > raw[i + 1].startMs) s.copy(endMs = maxOf(s.startMs + 1, raw[i + 1].startMs)) else s }
        }.sortedBy { it.startMs }
        val r = SubtitleSync.align(input, scene.speech()).segments.sortedBy { it.startMs }
        for (i in 0 until r.size - 1) assertTrue("line $i: ${r[i]} then ${r[i + 1]}", r[i].endMs <= r[i + 1].startMs)
    }

    @Test fun emptyList_isFine() {
        val r = SubtitleSync.align(emptyList(), SpeechActivity(BooleanArray(100) { true }))
        assertEquals(0, r.changed)
        assertTrue(r.segments.isEmpty())
    }
}
