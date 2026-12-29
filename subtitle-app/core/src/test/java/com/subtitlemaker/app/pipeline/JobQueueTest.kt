package com.subtitlemaker.app.pipeline

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.transcribe.TranscriberId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 여러 동영상을 한꺼번에 맡겨도 하나씩 차례로 처리한다: 멈췄던 작업을 먼저 잇고, 나머지는 맡긴 순서대로. */
class JobQueueTest {
    private fun job(id: Long, stage: Stage, createdAt: Long = id) = Job(
        id = id, displayName = "v$id", sourceUri = "content://v/$id", videoPath = null, durationMs = 0, stage = stage,
        progress = 0f, errorKind = null, errorMessage = null, language = null, chunkCount = 0, chunksDone = 0,
        chunkLanguages = emptyList(), inputTokens = 0, outputTokens = 0, createdAt = createdAt,
    )

    @Test fun next_isNullWhenNothingIsWaiting() =
        assertNull(JobQueue.next(listOf(job(1, Stage.DONE), job(2, Stage.FAILED), job(3, Stage.CANCELLED))))

    @Test fun next_resumesInterruptedJobBeforeWaitingOnes() =
        assertEquals(3L, JobQueue.next(listOf(job(1, Stage.QUEUED), job(2, Stage.QUEUED), job(3, Stage.TRANSCRIBING)))?.id)

    @Test fun next_takesWaitingJobsInArrivalOrder() =
        assertEquals(2L, JobQueue.next(listOf(job(5, Stage.QUEUED, createdAt = 50), job(2, Stage.QUEUED, createdAt = 20), job(9, Stage.DONE)))?.id)

    @Test fun ahead_countsJobsToBeProcessedFirst() {
        val jobs = listOf(job(4, Stage.DONE), job(3, Stage.QUEUED), job(2, Stage.QUEUED), job(1, Stage.COPYING))
        assertEquals(0, JobQueue.ahead(jobs, 1))
        assertEquals(1, JobQueue.ahead(jobs, 2))
        assertEquals(2, JobQueue.ahead(jobs, 3))
        assertNull(JobQueue.ahead(jobs, 4))
    }

    @Test fun order_jobCopiedAheadKeepsItsArrivalPlace() =
        // 기다리는 동안 동영상만 미리 복사하는 작업(COPYING)은 먼저 온 대기 작업을 앞지르지 않는다.
        assertEquals(
            listOf(1L, 2L, 3L),
            JobQueue.order(listOf(job(3, Stage.COPYING), job(2, Stage.QUEUED), job(1, Stage.TRANSCRIBING))).map { it.id },
        )

    @Test fun order_listsOnlyActiveJobs() =
        assertEquals(listOf(1L, 2L), JobQueue.order(listOf(job(2, Stage.QUEUED), job(3, Stage.FAILED), job(1, Stage.EXTRACTING))).map { it.id })

    @Test fun waitingText_saysHowManyComeFirst() {
        assertEquals("곧 시작해요", JobQueue.waitingText(0))
        assertEquals("곧 시작해요", JobQueue.waitingText(null))
        assertEquals("앞의 작업 2개를 마친 뒤 시작해요", JobQueue.waitingText(2))
    }

    @Test fun limit_followsSetting_butLocalEngineRunsOneAtATime() {
        assertEquals(2, JobQueue.limit(2, TranscriberId.GEMINI))
        assertEquals(4, JobQueue.limit(9, TranscriberId.GROQ))
        assertEquals(1, JobQueue.limit(0, TranscriberId.GEMINI))
        assertEquals(1, JobQueue.limit(3, TranscriberId.LOCAL))
    }

    @Test fun startable_fillsFreeSlotsInQueueOrder() {
        val jobs = listOf(job(1, Stage.QUEUED), job(2, Stage.QUEUED), job(3, Stage.QUEUED), job(4, Stage.TRANSCRIBING))
        // 4는 이미 돌고 있다: 남은 칸 2개에 맡긴 순서대로 1, 2.
        assertEquals(listOf(1L, 2L), JobQueue.startable(jobs, running = setOf(4L), limit = 3).map { it.id })
        assertEquals(emptyList<Long>(), JobQueue.startable(jobs, running = setOf(4L, 1L), limit = 2).map { it.id })
        // 건너뛸 작업(이번 차례에 다시 집지 않을 것)은 빼고 고른다.
        assertEquals(listOf(2L), JobQueue.startable(jobs, running = setOf(4L), limit = 2, skip = setOf(1L)).map { it.id })
    }

    @Test fun ahead_withParallelSlots_countsJobsThatMustFinishFirst() {
        val jobs = listOf(job(1, Stage.TRANSCRIBING), job(2, Stage.QUEUED), job(3, Stage.QUEUED), job(4, Stage.QUEUED))
        val pos = JobQueue.positions(jobs, limit = 2)
        assertEquals(0, pos[1L])
        assertEquals(0, pos[2L]) // 칸이 남아 곧 시작
        assertEquals(1, pos[3L])
        assertEquals(2, pos[4L])
        assertEquals(1, JobQueue.ahead(jobs, 3, limit = 2))
    }
}
