package com.subtitlemaker.app.ui

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage

/** 작업 목록 보기: 목록(작은 썸네일), 격자 2열, 격자 3열. */
enum class HomeView { LIST, GRID2, GRID3 }

/** 작업 목록 정렬. */
enum class JobSort { NEWEST, OLDEST, NAME, LENGTH, STATUS }

/** 작업 목록 거르기(탭). BURNED는 예전 설정과의 호환용이고, 지금은 [JobListing.arrange]의 burnedOnly로 거른다. */
enum class JobFilter { ALL, DONE, RUNNING, FAILED, BURNED }

/** 목록 한꺼번에 정리: 완성된 것, 실패·멈춘 것, 전부. */
enum class Cleanup { DONE, FAILED, ALL }

object JobListing {
    private val RUNNING = setOf(Stage.COPYING, Stage.EXTRACTING, Stage.TRANSCRIBING, Stage.TRANSLATING)

    /** RUNNING = QUEUED·COPYING·EXTRACTING·TRANSCRIBING·TRANSLATING, FAILED = FAILED·CANCELLED, BURNED = [burned]에 든 것.
     *  NAME: 대소문자 무시 이름순, LENGTH: lengths[id] ?: durationMs 긴 것 먼저, STATUS: 진행 중 → 대기 → 실패·멈춤 → 완료, 같으면 최신 먼저. */
    fun arrange(
        jobs: List<Job>,
        sort: JobSort,
        filter: JobFilter,
        burned: Set<Long>,
        lengths: Map<Long, Long>,
        burnedOnly: Boolean = false,
    ): List<Job> {
        val kept = jobs.filter { j -> matches(j, filter, burned) && (!burnedOnly || j.id in burned) }
        val newest = compareByDescending<Job> { it.createdAt }.thenByDescending { it.id }
        val order: Comparator<Job> = when (sort) {
            JobSort.NEWEST -> newest
            JobSort.OLDEST -> compareBy<Job> { it.createdAt }.thenBy { it.id }
            JobSort.NAME -> compareBy<Job, String>(String.CASE_INSENSITIVE_ORDER) { it.displayName }.then(newest)
            JobSort.LENGTH -> compareByDescending<Job> { lengths[it.id] ?: it.durationMs }.then(newest)
            JobSort.STATUS -> compareBy<Job> { statusRank(it.stage) }.then(newest)
        }
        return kept.sortedWith(order)
    }

    private fun matches(j: Job, filter: JobFilter, burned: Set<Long>): Boolean = when (filter) {
        JobFilter.ALL -> true
        JobFilter.DONE -> j.stage == Stage.DONE
        JobFilter.RUNNING -> j.stage == Stage.QUEUED || j.stage in RUNNING
        JobFilter.FAILED -> j.stage == Stage.FAILED || j.stage == Stage.CANCELLED
        JobFilter.BURNED -> j.id in burned
    }

    /** 탭(전체·진행·완성·실패)마다 작업 수. */
    fun counts(jobs: List<Job>): Map<JobFilter, Int> =
        listOf(JobFilter.ALL, JobFilter.RUNNING, JobFilter.DONE, JobFilter.FAILED).associateWith { f -> jobs.count { matches(it, f, emptySet()) } }

    /** 한꺼번에 정리할 작업. */
    fun cleanupTargets(jobs: List<Job>, kind: Cleanup): List<Job> = when (kind) {
        Cleanup.DONE -> jobs.filter { it.stage == Stage.DONE }
        Cleanup.FAILED -> jobs.filter { it.stage == Stage.FAILED || it.stage == Stage.CANCELLED }
        Cleanup.ALL -> jobs
    }

    private fun statusRank(stage: Stage): Int = when {
        stage in RUNNING -> 0
        stage == Stage.QUEUED -> 1
        stage == Stage.FAILED || stage == Stage.CANCELLED -> 2
        else -> 3
    }
}
