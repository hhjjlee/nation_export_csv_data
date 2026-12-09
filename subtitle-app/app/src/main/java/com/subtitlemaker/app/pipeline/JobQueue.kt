package com.subtitlemaker.app.pipeline

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage

/** 맡긴 자막 작업을 하나씩 차례로 처리하는 순서: 하다가 멈춘 작업을 먼저 잇고, 대기 중인 작업은 맡긴 순서대로. */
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

    /** [id] 앞에 먼저 처리할 작업 수. 처리할 작업이 아니면 null. */
    fun ahead(jobs: List<Job>, id: Long): Int? = order(jobs).indexOfFirst { it.id == id }.takeIf { it >= 0 }

    /** 대기 중인 작업에 보여 줄 말. [ahead]는 먼저 처리할 작업 수. */
    fun waitingText(ahead: Int?): String = if (ahead == null || ahead <= 0) "곧 시작해요" else "앞의 작업 ${ahead}개를 마친 뒤 시작해요"
}
