package com.subtitlemaker.app.play

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayLogicTest {
    @Test
    fun swipeSeek_fullWidthIsQuarterOfVideo_withinOneToFiveMinutes() {
        assertEquals(60_000, SwipeSeek.spanMs(100_000)) // 짧은 영상: 최소 60초
        assertEquals(150_000, SwipeSeek.spanMs(600_000))
        assertEquals(300_000, SwipeSeek.spanMs(7_200_000)) // 긴 영상: 최대 5분
        assertEquals(20_000, SwipeSeek.spanMs(20_000)) // 영상보다 길 수는 없다
        assertEquals(90_000, SwipeSeek.spanMs(0)) // 길이를 모를 때
    }

    @Test
    fun swipeSeek_deltaFollowsFingerDistance() {
        assertEquals(75_000, SwipeSeek.deltaMs(500f, 1000, 600_000))
        assertEquals(-75_000, SwipeSeek.deltaMs(-500f, 1000, 600_000))
        assertEquals(0, SwipeSeek.deltaMs(500f, 0, 600_000))
    }

    @Test
    fun swipeSeek_labelShowsSignedMoveAndTarget() {
        assertEquals("+0:15 → 1:15", SwipeSeek.label(60_000, 15_000, 600_000))
        assertEquals("-0:30 → 0:30", SwipeSeek.label(60_000, -30_000, 600_000))
        assertEquals("-1:00 → 0:00", SwipeSeek.label(60_000, -90_000, 600_000)) // 처음에서 멈춘다
    }

    @Test
    fun levelSwipe_upRaises_downLowers_andClamps() {
        assertEquals(0.75f, LevelSwipe.next(0.5f, -175f, 1000), 0.001f)
        assertEquals(0.25f, LevelSwipe.next(0.5f, 175f, 1000), 0.001f)
        assertEquals(1f, LevelSwipe.next(0.9f, -900f, 1000), 0.001f)
        assertEquals(0f, LevelSwipe.next(0.1f, 900f, 1000), 0.001f)
        assertEquals(0.5f, LevelSwipe.next(0.5f, 100f, 0), 0.001f)
        assertEquals("밝기 75%", LevelSwipe.label("밝기", 0.75f))
    }

    @Test
    fun abRepeat_pressCyclesStartEndOff() {
        val a = AbRepeat().press(10_000)
        assertEquals(AbRepeat(10_000, null), a)
        val ab = a.press(25_000)
        assertEquals(AbRepeat(10_000, 25_000), ab)
        assertEquals(AbRepeat(), ab.press(30_000))
    }

    @Test
    fun abRepeat_endBeforeStart_movesStartInstead() {
        assertEquals(AbRepeat(5_000, null), AbRepeat(10_000, null).press(5_000))
        assertEquals(AbRepeat(10_300, null), AbRepeat(10_000, null).press(10_300)) // 너무 짧은 구간
    }

    @Test
    fun abRepeat_loopsBackAtEnd_onlyWhenBothSet() {
        val ab = AbRepeat(10_000, 25_000)
        assertNull(ab.loopTo(20_000))
        assertEquals(10_000L, ab.loopTo(25_000))
        assertEquals(10_000L, ab.loopTo(5_000)) // 구간 앞으로 나가도 구간으로 돌아온다
        assertNull(AbRepeat(10_000, null).loopTo(99_000))
        assertEquals("A-B", AbRepeat().label())
        assertEquals("A 0:10 ~", AbRepeat(10_000, null).label())
        assertEquals("0:10 ~ 0:25", ab.label())
    }

    @Test
    fun resume_skipsBeginningAndEnding() {
        assertNull(ResumePlan.startAt(null))
        assertNull(ResumePlan.startAt(ResumeMark(8_000, 600_000, 1)))
        assertEquals(120_000L, ResumePlan.startAt(ResumeMark(120_000, 600_000, 1)))
        assertNull(ResumePlan.startAt(ResumeMark(595_000, 600_000, 1))) // 거의 다 봤으면 처음부터
        assertEquals(120_000L, ResumePlan.startAt(ResumeMark(120_000, 0, 1))) // 길이를 몰라도 이어 본다
    }

    @Test
    fun resumeBook_keepsNewestAndDropsFinished() {
        var book = ResumeBook()
        book = book.put("a", 120_000, 600_000, now = 1, max = 2)
        book = book.put("b", 130_000, 600_000, now = 2, max = 2)
        book = book.put("c", 140_000, 600_000, now = 3, max = 2)
        assertEquals(setOf("b", "c"), book.marks.keys)
        book = book.put("c", 599_000, 600_000, now = 4, max = 2) // 다 봤으면 지운다
        assertEquals(setOf("b"), book.marks.keys)
        assertEquals(book, ResumeBook.decode(book.encode()))
        assertEquals(ResumeBook(), ResumeBook.decode("깨진 글"))
        assertEquals(0.2f, ResumeBook().put("a", 120_000, 600_000, 1).fraction("a")!!, 0.001f)
        assertNull(book.fraction("없음"))
    }

    @Test
    fun subtitleShift_laterMeansSubtitleAppearsLater() {
        assertEquals(9_500L, SubtitleShift.lookupMs(10_000, 500))
        assertEquals(10_500L, SubtitleShift.lookupMs(10_000, -500))
        assertEquals("0.0초", SubtitleShift.label(0))
        assertEquals("+0.5초 (늦게)", SubtitleShift.label(500))
        assertEquals("-1.2초 (빠르게)", SubtitleShift.label(-1200))
    }

    private fun job(id: Long, name: String, uri: String, stage: Stage = Stage.DONE, created: Long = id) =
        Job(id, name, uri, null, 0, stage, 0f, null, null, null, 0, 0, emptyList(), 0, 0, created)

    @Test
    fun subtitleMatch_prefersSameAddress_thenSameName_thenFinishedAndNewest() {
        val jobs = listOf(
            job(1, "a.mp4", "content://x/1"),
            job(2, "b.mp4", "content://x/2", Stage.TRANSCRIBING),
            job(3, "B.MP4", "content://x/3"),
            job(4, "b.mp4", "content://x/4"),
        )
        assertEquals(1L, SubtitleMatch.find("content://x/1", "다른 이름.mp4", jobs)?.id)
        assertEquals(4L, SubtitleMatch.find("content://y/9", "b.mp4", jobs)?.id) // 끝난 작업 가운데 가장 새것
        assertEquals(2L, SubtitleMatch.find("content://y/9", "b.mp4", jobs.take(2))?.id) // 끝난 것이 없으면 진행 중인 것
        assertNull(SubtitleMatch.find("content://y/9", "c.mp4", jobs))
        assertNull(SubtitleMatch.find("content://y/9", "", jobs))
    }

    private fun video(name: String, folder: String, added: Long, size: Long = 1) = LibraryVideo("content://v/$name", name, folder, 60_000, size, added)

    @Test
    fun library_foldersCountedAndSortedByName() {
        val all = listOf(video("a.mp4", "Movies", 1), video("b.mp4", "Camera", 2), video("c.mp4", "Movies", 3))
        assertEquals(listOf(VideoLibrary.Folder("Camera", 1), VideoLibrary.Folder("Movies", 2)), VideoLibrary.folders(all))
    }

    @Test
    fun library_filtersByFolderAndWords_andSorts() {
        val all = listOf(video("b10.mp4", "Movies", 1, 30), video("b2.mp4", "Movies", 3, 10), video("x.mp4", "Camera", 2, 20))
        assertEquals(listOf("b2.mp4", "x.mp4", "b10.mp4"), VideoLibrary.shown(all, null, "", LibrarySort.RECENT).map { it.name })
        assertEquals(listOf("b2.mp4", "b10.mp4"), VideoLibrary.shown(all, "Movies", "", LibrarySort.NAME).map { it.name }) // 숫자는 크기순
        assertEquals(listOf("b10.mp4", "x.mp4", "b2.mp4"), VideoLibrary.shown(all, null, "", LibrarySort.SIZE).map { it.name })
        assertEquals(listOf("x.mp4"), VideoLibrary.shown(all, null, " X ", LibrarySort.NAME).map { it.name })
        assertTrue(VideoLibrary.shown(all, "없는 폴더", "", LibrarySort.NAME).isEmpty())
    }
}
