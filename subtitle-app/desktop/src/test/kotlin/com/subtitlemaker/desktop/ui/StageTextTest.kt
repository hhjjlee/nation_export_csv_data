package com.subtitlemaker.desktop.ui

import com.subtitlemaker.app.data.ErrorKind
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.BurnInState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StageTextTest {
    private fun job(stage: Stage, progress: Float = 0f, kind: ErrorKind? = null, msg: String? = null) = Job(
        1, "a.mp4", "a.mp4", null, 0, stage, progress, kind, msg, null, 0, 0, emptyList(), 0, 0, 0,
    )

    @Test
    fun runningStages_showPercent() {
        assertEquals("소리를 꺼내는 중 · 37%", StageText.status(job(Stage.EXTRACTING, 0.371f), ahead = null, lines = 0, burn = null))
        assertEquals("받아쓰는 중 · 5%", StageText.status(job(Stage.TRANSCRIBING, 0.05f), null, 0, null))
        assertEquals("번역하는 중 · 100%", StageText.status(job(Stage.TRANSLATING, 1f), null, 0, null))
    }

    @Test
    fun queued_saysHowManyAreAhead() {
        assertEquals("앞의 작업 2개를 마친 뒤 시작해요", StageText.status(job(Stage.QUEUED), ahead = 2, lines = 0, burn = null))
        assertEquals("곧 시작해요", StageText.status(job(Stage.QUEUED), ahead = 0, lines = 0, burn = null))
    }

    @Test
    fun done_showsLines_andBurnState() {
        assertEquals("완성 · 자막 120줄", StageText.status(job(Stage.DONE), null, 120, null))
        assertEquals("완성 · 자막 3줄 · 자막 입힌 동영상 만드는 중 · 40%", StageText.status(job(Stage.DONE), null, 3, BurnInState(true, 0.4f, 0)))
    }

    @Test
    fun failures_useThePhoneWording_withTheRightEngine() {
        assertEquals("설정에서 Claude API 키를 입력해 주세요.", StageText.status(job(Stage.FAILED, kind = ErrorKind.MISSING_KEY, msg = "Claude"), null, 0, null))
        assertTrue(StageText.status(job(Stage.FAILED, kind = ErrorKind.BILLING, msg = "visit ai.studio to add credits"), null, 0, null).startsWith("Gemini API 크레딧"))
        assertEquals("멈췄어요. 다시 시도하면 끝난 부분부터 이어서 해요.", StageText.status(job(Stage.CANCELLED), null, 0, null))
    }

    @Test
    fun canEdit_onlyWhenNotRunning_andThereAreLines() {
        // 처리 중에는 자막이 계속 늘어나므로 "편집" 단추를 숨긴다(완성은 "편집·싱크" 단추가 따로 있다).
        assertTrue(StageText.canEdit(job(Stage.FAILED), lines = 3))
        assertTrue(StageText.canEdit(job(Stage.CANCELLED), lines = 3))
        assertFalse(StageText.canEdit(job(Stage.TRANSCRIBING), lines = 3))
        assertFalse(StageText.canEdit(job(Stage.TRANSLATING), lines = 3))
        assertFalse("자막이 아직 없으면 편집할 게 없다", StageText.canEdit(job(Stage.FAILED), lines = 0))
        assertFalse("완성은 전용 단추가 따로 있다", StageText.canEdit(job(Stage.DONE), lines = 3))
    }

    @Test
    fun detail_onlyForKindsThatShowIt() {
        assertEquals("서버 설명", StageText.detail(job(Stage.FAILED, kind = ErrorKind.UNKNOWN, msg = "서버 설명")))
        assertEquals(null, StageText.detail(job(Stage.FAILED, kind = ErrorKind.AUTH, msg = "401")))
        assertEquals(null, StageText.detail(job(Stage.DONE)))
    }
}
