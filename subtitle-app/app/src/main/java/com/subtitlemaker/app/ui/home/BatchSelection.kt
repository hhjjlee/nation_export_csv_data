package com.subtitlemaker.app.ui.home

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage

/** 홈에서 여러 작업을 골라 한꺼번에 할 때, 일마다 해당하는 작업만 고른다. */
object BatchSelection {
    /** 다시 시도할 수 있는 작업: 실패했거나 취소한 것. */
    fun retryable(jobs: List<Job>): List<Job> = jobs.filter { it.stage == Stage.FAILED || it.stage == Stage.CANCELLED }

    /** 내보낼 수 있는 작업: 자막이 완성된 것. */
    fun exportable(jobs: List<Job>): List<Job> = jobs.filter { it.stage == Stage.DONE }

    /** 고른 [selected]개 중 [used]개만 했을 때 덧붙일 말. */
    fun skippedNote(selected: Int, used: Int, what: String): String =
        if (selected > used) " ($what ${selected - used}개는 뺐어요)" else ""
}
