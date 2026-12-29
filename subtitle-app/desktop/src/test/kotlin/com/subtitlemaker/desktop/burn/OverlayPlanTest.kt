package com.subtitlemaker.desktop.burn

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayPlanTest {
    private fun seg(i: Int, s: Long, e: Long, src: String, ko: String? = null) = Segment(i, s, e, src, ko)

    @Test
    fun gapsBecomeBlank_andTheTimelineHasNoHoles() {
        val plan = OverlayPlan.of(listOf(seg(0, 1000, 2000, "a", "가"), seg(1, 3000, 4500, "b", "나")), SubtitleMode.KOREAN)
        assertEquals(
            listOf(OverlayEntry(null, 0, 1000), OverlayEntry("가", 1000, 2000), OverlayEntry(null, 2000, 3000), OverlayEntry("나", 3000, 4500)),
            plan,
        )
    }

    @Test
    fun touchingLinesWithTheSameText_areMerged() {
        val plan = OverlayPlan.of(listOf(seg(0, 0, 1000, "a", "같음"), seg(1, 1000, 2000, "b", "같음")), SubtitleMode.KOREAN)
        assertEquals(listOf(OverlayEntry("같음", 0, 2000)), plan)
    }

    @Test
    fun dualMode_showsBothLines_untranslatedShowsSource() {
        val plan = OverlayPlan.of(listOf(seg(0, 0, 1000, "hello", "안녕"), seg(1, 1000, 2000, "bye")), SubtitleMode.DUAL)
        assertEquals(listOf("hello\n안녕", "bye"), plan.map { it.text })
    }

    @Test
    fun overlappingLines_neverGoBackInTime() {
        val plan = OverlayPlan.of(listOf(seg(0, 0, 3000, "a"), seg(1, 1000, 2000, "b"), seg(2, 2500, 4000, "c")), SubtitleMode.SOURCE)
        plan.zipWithNext().forEach { (x, y) -> assertEquals(x.endMs, y.startMs) }
        assertTrue(plan.all { it.endMs > it.startMs })
        assertEquals(4000, plan.last().endMs)
    }

    @Test
    fun blankTextAndBrokenTimes_areSkipped() {
        val plan = OverlayPlan.of(listOf(seg(0, 0, 1000, "  "), seg(1, 2000, 1500, "거꾸로"), seg(2, 2000, 2500, "ok")), SubtitleMode.SOURCE)
        assertEquals(listOf(OverlayEntry(null, 0, 2000), OverlayEntry("ok", 2000, 2500)), plan)
    }

    @Test
    fun concatScript_usesFileNamesOnly_andRepeatsTheLastPicture() {
        val text = OverlayPlan.concatScript(listOf("blank.png" to 1000L, "c1.png" to 1500L))
        assertEquals("ffconcat version 1.0\nfile 'blank.png'\nduration 1.000\nfile 'c1.png'\nduration 1.500\nfile 'blank.png'\n", text)
    }
}
