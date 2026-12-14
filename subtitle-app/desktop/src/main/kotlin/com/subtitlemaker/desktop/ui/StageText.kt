package com.subtitlemaker.desktop.ui

import com.subtitlemaker.app.data.ErrorKind
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.BurnInState
import com.subtitlemaker.app.pipeline.JobQueue
import com.subtitlemaker.app.ui.billingEngineOf
import com.subtitlemaker.app.ui.messageKo
import com.subtitlemaker.app.ui.showsDetail

/** 작업 목록에 보여 줄 상태 글. 오류 문구는 휴대폰 앱과 같은 것을 쓴다. */
object StageText {
    fun status(job: Job, ahead: Int?, lines: Int, burn: BurnInState?): String {
        val pct = "${(job.progress.coerceIn(0f, 1f) * 100).toInt()}%"
        return when (job.stage) {
            Stage.QUEUED -> JobQueue.waitingText(ahead)
            Stage.COPYING -> "준비하는 중"
            Stage.EXTRACTING -> "소리를 꺼내는 중 · $pct"
            Stage.TRANSCRIBING -> "받아쓰는 중 · $pct"
            Stage.TRANSLATING -> "번역하는 중 · $pct"
            Stage.DONE -> listOfNotNull("완성 · 자막 ${lines}줄", burn?.text()).joinToString(" · ")
            Stage.FAILED -> error(job)
            Stage.CANCELLED -> "멈췄어요. 다시 시도하면 끝난 부분부터 이어서 해요."
        }
    }

    /** 실패 문구 아래에 덧붙일 자세한 설명(서버 설명 등). 없으면 null. */
    fun detail(job: Job): String? {
        if (job.stage != Stage.FAILED) return null
        val kind = job.errorKind ?: ErrorKind.UNKNOWN
        return job.errorMessage?.trim()?.takeIf { kind.showsDetail() && it.isNotEmpty() }
    }

    fun isRunning(job: Job): Boolean = job.stage in setOf(Stage.COPYING, Stage.EXTRACTING, Stage.TRANSCRIBING, Stage.TRANSLATING)

    private fun error(job: Job): String {
        val kind = job.errorKind ?: ErrorKind.UNKNOWN
        val engine = when (kind) {
            ErrorKind.MISSING_KEY -> job.errorMessage
            ErrorKind.BILLING -> billingEngineOf(job.errorMessage)
            else -> null
        }
        return kind.messageKo(engine)
    }
}
