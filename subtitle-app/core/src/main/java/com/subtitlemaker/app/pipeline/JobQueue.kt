package com.subtitlemaker.app.pipeline

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.transcribe.TranscriberId

/**
 * 맡긴 자막 작업을 처리하는 순서: 하다가 멈춘 작업을 먼저 잇고, 대기 중인 작업은 맡긴 순서대로.
 * 설정한 수([limit])만큼 동시에 처리한다.
 */
object JobQueue {
    val ACTIVE = setOf(Stage.QUEUED, Stage.COPYING, Stage.EXTRACTING, Stage.TRANSCRIBING, Stage.TRANSLATING)

    fun order(jobs: List<Job>): List<Job> =
        jobs.filter { it.stage in ACTIVE }.sortedWith(compareBy<Job>({ waiting(it) }, { it.createdAt }, { it.id }))

    /**
     * 아직 차례가 오지 않은 작업. 동영상 복사 중(COPYING)도 여기에 든다: 기다리는 동안 미리 복사하는 작업이 먼저 온 작업을
     * 앞지르지 않게. 소리 추출 이후 단계에서 멈춘 작업(앱이 강제로 꺼진 경우)은 이어서 먼저 처리한다.
     */
    private fun waiting(job: Job) = job.stage == Stage.QUEUED || job.stage == Stage.COPYING

    fun next(jobs: List<Job>): Job? = order(jobs).firstOrNull()

    const val MAX_PARALLEL = 4

    /** 동시에 처리할 작업 수: 설정값(1~[MAX_PARALLEL]). 폰 안에서 받아쓰기는 휴대폰 CPU·메모리를 많이 써서 늘 하나씩. */
    fun limit(parallel: Int, transcriber: TranscriberId): Int =
        if (transcriber == TranscriberId.LOCAL) 1 else parallel.coerceIn(1, MAX_PARALLEL)

    /** 지금 새로 시작할 작업: 처리 순서대로, 이미 도는 것([running])과 [skip]을 빼고 빈 칸 수만큼. */
    fun startable(jobs: List<Job>, running: Set<Long>, limit: Int, skip: Set<Long> = emptySet()): List<Job> =
        order(jobs).filter { it.id !in running && it.id !in skip }.take((limit - running.size).coerceAtLeast(0))

    /** 작업마다 그보다 먼저 끝나야 시작할 수 있는 작업 수(동시에 [limit]개). 앞쪽 [limit]개는 0(처리 중이거나 곧 시작). */
    fun positions(jobs: List<Job>, limit: Int = 1): Map<Long, Int> =
        order(jobs).withIndex().associate { (i, j) -> j.id to (i - limit + 1).coerceAtLeast(0) }

    /** [id]보다 먼저 끝나야 할 작업 수. 처리할 작업이 아니면 null. */
    fun ahead(jobs: List<Job>, id: Long, limit: Int = 1): Int? = positions(jobs, limit)[id]

    /** 대기 중인 작업에 보여 줄 말. [ahead]는 먼저 처리할 작업 수. */
    fun waitingText(ahead: Int?): String = if (ahead == null || ahead <= 0) "곧 시작해요" else "앞의 작업 ${ahead}개를 마친 뒤 시작해요"
}
