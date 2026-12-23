package com.subtitlemaker.app.cut

import com.subtitlemaker.app.model.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CutSubtitlesTest {
    // 동영상 0: 0~10초, 동영상 1: 0~4초.
    private val subs = listOf(
        CutSubtitle(0, 1_000, 2_000, "하나"),
        CutSubtitle(0, 5_000, 7_000, "둘"),
        CutSubtitle(1, 500, 1_500, "셋"),
    )

    @Test fun wholeVideos_inOrder() {
        val clips = listOf(CutClip(0, 0, 10_000), CutClip(1, 0, 4_000))
        assertEquals(
            listOf(
                CutSubtitles.Line(0, 1_000, 2_000, "하나"),
                CutSubtitles.Line(1, 5_000, 7_000, "둘"),
                CutSubtitles.Line(2, 10_500, 11_500, "셋"),
            ),
            CutSubtitles.onTimeline(clips, subs),
        )
    }

    @Test fun cutAway_linesDisappear_andPartlyCutLinesAreTrimmed() {
        val clips = listOf(CutClip(0, 0, 1_500), CutClip(0, 6_000, 10_000))
        assertEquals(
            listOf(CutSubtitles.Line(0, 1_000, 1_500, "하나"), CutSubtitles.Line(1, 1_500, 2_500, "둘")),
            CutSubtitles.onTimeline(clips, subs),
        )
    }

    @Test fun reorderedClips_carryTheirLines() {
        val clips = listOf(CutClip(1, 0, 4_000), CutClip(0, 0, 10_000))
        assertEquals(listOf(500L, 5_000L, 9_000L), CutSubtitles.onTimeline(clips, subs).map { it.startMs })
    }

    @Test fun tinyLeftovers_areDropped() {
        val clips = listOf(CutClip(0, 1_950, 10_000))
        assertEquals(listOf("둘"), CutSubtitles.onTimeline(clips, subs).map { it.text })
    }

    @Test fun toSource_findsVideoAndClampsToThatPiece() {
        val clips = listOf(CutClip(0, 0, 2_000), CutClip(1, 0, 4_000))
        assertEquals(CutSubtitle(1, 500, 1_500, "x"), CutSubtitles.toSource(clips, 2_500, 3_500, "x"))
        // 끝이 조각을 넘으면 그 조각 끝에서 자른다.
        assertEquals(CutSubtitle(0, 1_000, 2_000, "x"), CutSubtitles.toSource(clips, 1_000, 3_000, "x"))
        assertNull(CutSubtitles.toSource(clips, 1_990, 2_000, "x"))
        assertNull(CutSubtitles.toSource(emptyList(), 0, 1_000, "x"))
    }

    @Test fun segments_forExport_andSrt() {
        val clips = listOf(CutClip(0, 0, 10_000))
        assertEquals(
            listOf(Segment(0, 1_000, 2_000, "하나"), Segment(1, 5_000, 7_000, "둘")),
            CutSubtitles.segments(clips, subs),
        )
    }

    @Test fun replaceSource_swapsOnlyThatVideosLines() {
        val fresh = listOf(Segment(0, 100, 900, "src", "새 줄"), Segment(1, 1_000, 1_800, "only source", null))
        val out = CutSubtitles.replaceSource(subs, 1, fresh)
        assertEquals(listOf("하나", "둘", "새 줄", "only source"), out.map { it.text })
        assertEquals(listOf(0, 0, 1, 1), out.map { it.source })
    }

    @Test fun placed_pointsBackToStoredLine() {
        val clips = listOf(CutClip(1, 0, 4_000), CutClip(0, 0, 10_000))
        val placed = CutSubtitles.placed(clips, subs)
        assertEquals(listOf(subs[2], subs[0], subs[1]), placed.map { it.sub })
        assertEquals(CutSubtitles.onTimeline(clips, subs), placed.map { it.line })
    }

    @Test fun replaceSource_canUseOwnText() {
        val out = CutSubtitles.replaceSource(emptyList(), 0, listOf(Segment(0, 0, 900, "원문", "번역"))) { "${it.source}/${it.korean}" }
        assertEquals("원문/번역", out.single().text)
    }
}
