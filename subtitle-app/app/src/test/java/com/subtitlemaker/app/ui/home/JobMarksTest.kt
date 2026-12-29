package com.subtitlemaker.app.ui.home

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.SegmentCount
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.BurnInState
import com.subtitlemaker.app.export.JobOutput
import com.subtitlemaker.app.pipeline.JobQueue
import com.subtitlemaker.app.pipeline.labelKo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 작업 목록에 완성 여부, 자막 줄 수, 자막 파일 저장 여부, 자막 입힌 동영상 여부를 표시한다. */
class JobMarksTest {
    private fun job(stage: Stage = Stage.DONE) = Job(
        id = 1, displayName = "v.mp4", sourceUri = "content://v/1", videoPath = null, durationMs = 0, stage = stage,
        progress = 0f, errorKind = null, errorMessage = null, language = null, chunkCount = 0, chunksDone = 0,
        chunkLanguages = emptyList(), inputTokens = 0, outputTokens = 0, createdAt = 1,
    )

    private fun texts(output: JobOutput? = null, burn: BurnInState? = null, burnedExists: Boolean? = null, audioShort: Boolean = false, stage: Stage = Stage.DONE) =
        JobMarks.marks(job(stage), output, burn, burnedExists, audioShort).map { it.text }

    @Test fun status_done_showsSubtitleLines() {
        assertEquals("완료 · 자막 120줄", JobMarks.status(job(), null, SegmentCount(120, 0)))
        assertEquals("완료 · 자막 120줄 · 번역 안 된 3줄", JobMarks.status(job(), null, SegmentCount(120, 3)))
        assertEquals("완료 · 자막 없음", JobMarks.status(job(), null, SegmentCount(0, 0)))
        assertEquals("완료", JobMarks.status(job(), null, null))
    }

    @Test fun status_koreanVideo_doesNotCountUntranslated() {
        val ko = job().copy(language = "ko")
        assertEquals("완료 · 자막 120줄 · 한국어", JobMarks.status(ko, null, SegmentCount(120, 120)))
    }

    @Test fun failedMark_carriesReason() {
        val marks = JobMarks.marks(job(), JobOutput(burnFailedAt = 1, burnFailReason = "권한 없음"), null, null, false)
        assertEquals("권한 없음", marks.first { it.text == "자막 입힌 영상 만들기 실패" }.detail)
    }

    @Test fun status_otherStages_unchanged() {
        assertEquals("대기 중 · " + JobQueue.waitingText(2), JobMarks.status(job(Stage.QUEUED), 2, null))
        assertEquals(Stage.TRANSCRIBING.labelKo(), JobMarks.status(job(Stage.TRANSCRIBING), null, SegmentCount(5, 5)))
    }

    @Test fun done_nothingExportedYet() =
        assertEquals(listOf("완성", "자막 파일 저장 안 함", "자막 입힌 영상 없음"), texts())

    @Test fun done_everythingExported() = assertEquals(
        listOf("완성", "자막 파일 저장함", "자막 입힌 영상 있음"),
        texts(JobOutput(srtSavedAt = 1, burnedAt = 2, burnedUri = "content://m/1"), burnedExists = true),
    )

    @Test fun burnedVideo_deletedFromGallery() =
        assertEquals("자막 입힌 영상 지워짐", texts(JobOutput(burnedAt = 2, burnedUri = "content://m/1"), burnedExists = false).last())

    // 이 기능 전에 만든 동영상: 기록은 없어도 갤러리에서 찾으면 있다고 표시한다.
    @Test fun burnedVideo_foundWithoutRecord() = assertEquals("자막 입힌 영상 있음", texts(burnedExists = true).last())

    @Test fun burnFailed() = assertEquals("자막 입힌 영상 만들기 실패", texts(JobOutput(burnFailedAt = 3)).last())

    // 만드는 중·대기 중이면 아래 진행 줄이 따로 보이므로 표시를 겹쳐 달지 않는다.
    @Test fun burning_hasNoBurnMark() =
        assertEquals(listOf("완성", "자막 파일 저장 안 함"), texts(burn = BurnInState(true, 0.4f, 0)))

    @Test fun makingAnEditedVideo_keepsTheBurnMark() =
        // 편집한 동영상을 만드는 동안에도 자막 입힌 영상이 있는지는 그대로 보여 준다.
        assertEquals(
            listOf("완성", "자막 파일 저장 안 함", "자막 입힌 영상 있음"),
            texts(JobOutput(burnedAt = 2, burnedUri = "content://m/1"), burn = BurnInState(true, 0.4f, 0, edit = true), burnedExists = true),
        )

    @Test fun shortAudio_isWarned() {
        val marks = JobMarks.marks(job(), null, null, null, audioShort = true)
        assertEquals("소리 일부만", marks[1].text)
        assertEquals(MarkTone.WARN, marks[1].tone)
    }

    @Test fun notDone_hasNoMarks() {
        assertTrue(texts(stage = Stage.TRANSLATING).isEmpty())
        assertTrue(texts(stage = Stage.FAILED, output = JobOutput(srtSavedAt = 1)).isEmpty())
    }

    @Test fun done_fileIncomplete_saysSoInsteadOfSoundShort() {
        val t = JobMarks.marks(job(), null, null, null, audioShort = true, fileIncomplete = true).map { it.text }
        assertTrue(t.toString(), "파일 덜 받아짐" in t && "소리 일부만" !in t)
    }

    @Test fun badge_isOneColoredWordPerStage() {
        assertEquals(JobMark("완성", MarkTone.DONE), JobMarks.badge(job()))
        assertEquals(JobMark("대기", MarkTone.INFO), JobMarks.badge(job(Stage.QUEUED)))
        assertEquals(JobMark("진행 중", MarkTone.INFO), JobMarks.badge(job(Stage.TRANSCRIBING)))
        assertEquals(JobMark("실패", MarkTone.WARN), JobMarks.badge(job(Stage.FAILED)))
        assertEquals(JobMark("멈춤", MarkTone.WARN), JobMarks.badge(job(Stage.CANCELLED)))
    }

    @Test fun detail_isTheLineNextToTheBadge() {
        assertEquals("자막 120줄", JobMarks.detail(job(), null, SegmentCount(120, 0)))
        assertEquals("자막 120줄 · 한국어", JobMarks.detail(job().copy(language = "ko"), null, SegmentCount(120, 120)))
        assertEquals("자막 120줄 · 번역 안 된 3줄", JobMarks.detail(job(), null, SegmentCount(120, 3)))
        assertEquals(JobQueue.waitingText(2), JobMarks.detail(job(Stage.QUEUED), 2, null))
        assertEquals(Stage.TRANSCRIBING.labelKo() + " · 42%", JobMarks.detail(job(Stage.TRANSCRIBING).copy(progress = 0.42f), null, null))
        assertEquals("소리를 꺼내지 못했어요", JobMarks.detail(job(Stage.FAILED).copy(errorMessage = "소리를 꺼내지 못했어요\n자세한 내용"), null, null))
        assertEquals("실패했어요", JobMarks.detail(job(Stage.FAILED), null, null))
        assertEquals("멈췄어요", JobMarks.detail(job(Stage.CANCELLED), null, null))
    }

    @Test fun compact_dropsTheObviousAndTheAbsent() {
        val marks = JobMarks.marks(job(), JobOutput(srtSavedAt = 1), null, null, false)
        // "완성"은 배지가, "없음"은 표시가 없는 것으로 알 수 있다.
        assertEquals(listOf("SRT 저장함"), JobMarks.compact(marks).map { it.text })
        val full = JobMarks.marks(job(), JobOutput(burnedAt = 2, burnedUri = "u", originalDeletedAt = 3), null, true, true)
        assertEquals(listOf("소리 일부만", "영상 있음", "원본 지움"), JobMarks.compact(full).map { it.text })
        val failed = JobMarks.marks(job(), JobOutput(burnFailedAt = 1, burnFailReason = "까닭"), null, null, false)
        assertEquals(listOf(JobMark("영상 만들기 실패", MarkTone.WARN, "까닭")), JobMarks.compact(failed))
    }
}
