package com.subtitlemaker.app.ui.home

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.SegmentCount
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.BurnInState
import com.subtitlemaker.app.export.JobOutput
import com.subtitlemaker.app.pipeline.JobQueue
import com.subtitlemaker.app.pipeline.labelKo

/** 표시의 느낌: 다 됨(초록 ✓), 알림(회색), 주의(⚠). */
enum class MarkTone { DONE, INFO, WARN }

/** [detail]: 눌렀을 때 보여 줄 자세한 설명(예: 실패 까닭). */
data class JobMark(val text: String, val tone: MarkTone, val detail: String? = null)

/** 작업 목록 한 줄의 상태 문구와 표시(완성 여부, 자막 파일 저장 여부, 자막 입힌 동영상 여부). */
object JobMarks {
    /** 상태 줄. 완성된 작업은 자막 줄 수(번역이 빈 줄이 있으면 그 수도)를 함께 보여 준다. */
    fun status(job: Job, ahead: Int?, counts: SegmentCount?): String = when (job.stage) {
        Stage.QUEUED -> "대기 중 · " + JobQueue.waitingText(ahead)
        Stage.DONE -> when {
            counts == null -> job.stage.labelKo()
            counts.lines == 0 -> "${job.stage.labelKo()} · 자막 없음"
            // 한국어 동영상은 번역하지 않고 받아쓴 글을 그대로 자막으로 쓴다.
            job.language == "ko" -> "${job.stage.labelKo()} · 자막 ${counts.lines}줄 · 한국어"
            counts.untranslated > 0 -> "${job.stage.labelKo()} · 자막 ${counts.lines}줄 · 번역 안 된 ${counts.untranslated}줄"
            else -> "${job.stage.labelKo()} · 자막 ${counts.lines}줄"
        }
        else -> job.stage.labelKo()
    }

    /**
     * 완성된 작업의 표시. [burn]: 자막 입힌 동영상을 만드는 중·기다리는 중이면 그 상태(그때는 아래 진행 줄이 따로 보여 표시를
     * 달지 않는다). [burnedExists]: 갤러리에 자막 입힌 동영상이 있는지(모르면 null). [audioShort]: 소리가 일부만 나왔다.
     * [fileIncomplete]: 그 까닭이 동영상 파일이 덜 받아졌기 때문이다.
     */
    fun marks(
        job: Job,
        output: JobOutput?,
        burn: BurnInState?,
        burnedExists: Boolean?,
        audioShort: Boolean,
        fileIncomplete: Boolean = false,
    ): List<JobMark> {
        if (job.stage != Stage.DONE) return emptyList()
        val marks = mutableListOf(JobMark("완성", MarkTone.DONE))
        if (fileIncomplete) marks += JobMark("파일 덜 받아짐", MarkTone.WARN)
        else if (audioShort) marks += JobMark("소리 일부만", MarkTone.WARN)
        marks += if (output?.srtSavedAt != null) JobMark("자막 파일 저장함", MarkTone.DONE) else JobMark("자막 파일 저장 안 함", MarkTone.INFO)
        if (burn == null) {
            marks += when {
                burnedExists == true -> JobMark("자막 입힌 영상 있음", MarkTone.DONE)
                output?.burnedAt != null && burnedExists == false -> JobMark("자막 입힌 영상 지워짐", MarkTone.INFO)
                output?.burnedAt != null -> JobMark("자막 입힌 영상 있음", MarkTone.DONE)
                output?.burnFailedAt != null -> JobMark("자막 입힌 영상 만들기 실패", MarkTone.WARN, output.burnFailReason)
                else -> JobMark("자막 입힌 영상 없음", MarkTone.INFO)
            }
        }
        if (output?.originalDeletedAt != null) marks += JobMark("원본 지움", MarkTone.INFO)
        return marks
    }
}
