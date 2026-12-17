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
     * 달지 않는다. 편집한 동영상을 만드는 중이면 자막 입힌 동영상과 상관없으므로 표시를 그대로 단다). [burnedExists]: 갤러리에 자막 입힌 동영상이 있는지(모르면 null). [audioShort]: 소리가 일부만 나왔다.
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
        if (burn == null || burn.edit) {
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

    /** 카드의 색 배지 하나: 대기·진행 중·완성·실패·멈춤. */
    fun badge(job: Job): JobMark = when (job.stage) {
        Stage.QUEUED -> JobMark("대기", MarkTone.INFO)
        Stage.DONE -> JobMark("완성", MarkTone.DONE)
        Stage.FAILED -> JobMark("실패", MarkTone.WARN)
        Stage.CANCELLED -> JobMark("멈춤", MarkTone.WARN)
        else -> JobMark("진행 중", MarkTone.INFO)
    }

    /** 배지 옆 한 줄: 완성은 자막 줄 수, 대기는 차례, 진행 중은 단계와 %, 실패는 까닭의 첫 줄. */
    fun detail(job: Job, ahead: Int?, counts: SegmentCount?): String = when (job.stage) {
        Stage.QUEUED -> JobQueue.waitingText(ahead)
        Stage.DONE -> when {
            counts == null -> "자막 완성"
            counts.lines == 0 -> "자막 없음"
            job.language == "ko" -> "자막 ${counts.lines}줄 · 한국어"
            counts.untranslated > 0 -> "자막 ${counts.lines}줄 · 번역 안 된 ${counts.untranslated}줄"
            else -> "자막 ${counts.lines}줄"
        }
        Stage.FAILED -> job.errorMessage?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: "실패했어요"
        Stage.CANCELLED -> "멈췄어요"
        else -> {
            val percent = (job.progress * 100).toInt().coerceIn(0, 100)
            job.stage.labelKo() + if (percent > 0) " · $percent%" else ""
        }
    }

    private val SHORT = mapOf(
        "자막 파일 저장함" to "SRT 저장함",
        "자막 입힌 영상 있음" to "영상 있음",
        "자막 입힌 영상 지워짐" to "영상 지워짐",
        "자막 입힌 영상 만들기 실패" to "영상 만들기 실패",
    )
    private val OBVIOUS = setOf("완성", "자막 파일 저장 안 함", "자막 입힌 영상 없음")

    /** 간결한 카드용: "완성"(배지가 보여 줌)과 "안 함·없음"(표시가 없으면 알 수 있음)을 빼고 짧은 말로. */
    fun compact(marks: List<JobMark>): List<JobMark> =
        marks.filter { it.text !in OBVIOUS }.map { it.copy(text = SHORT[it.text] ?: it.text) }
}
