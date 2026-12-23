package com.subtitlemaker.app.ui

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import org.junit.Assert.assertEquals
import org.junit.Test

class JobListingTest {
    private fun job(id: Long, stage: Stage, createdAt: Long, name: String = "v$id.mp4", duration: Long = 0) = Job(
        id = id, displayName = name, sourceUri = "content://x/$id", videoPath = null, durationMs = duration, stage = stage,
        progress = 0f, errorKind = null, errorMessage = null, language = null, chunkCount = 0, chunksDone = 0,
        chunkLanguages = emptyList(), inputTokens = 0, outputTokens = 0, createdAt = createdAt,
    )

    private val jobs = listOf(
        job(1, Stage.DONE, 100, "banana.mp4", 50_000),
        job(2, Stage.QUEUED, 200, "Apple.mp4", 10_000),
        job(3, Stage.TRANSCRIBING, 300, "cherry.mp4", 30_000),
        job(4, Stage.FAILED, 400, "date.mp4", 20_000),
        job(5, Stage.CANCELLED, 500, "apricot.mp4", 0),
        job(6, Stage.DONE, 600, "Elder.mp4", 40_000),
    )

    private fun ids(sort: JobSort, filter: JobFilter = JobFilter.ALL, burned: Set<Long> = emptySet(), lengths: Map<Long, Long> = emptyMap()) =
        JobListing.arrange(jobs, sort, filter, burned, lengths).map { it.id }

    @Test fun filter_running_includesQueued() = assertEquals(listOf(3L, 2L), ids(JobSort.NEWEST, JobFilter.RUNNING))

    @Test fun filter_failed_includesCancelled() = assertEquals(listOf(5L, 4L), ids(JobSort.NEWEST, JobFilter.FAILED))

    @Test fun filter_burned() {
        assertEquals(listOf(6L, 1L), ids(JobSort.NEWEST, JobFilter.DONE))
        assertEquals(listOf(1L), ids(JobSort.NEWEST, JobFilter.BURNED, burned = setOf(1L)))
    }

    @Test fun sort_name_ignoresCase() = assertEquals(listOf(2L, 5L, 1L, 3L, 4L, 6L), ids(JobSort.NAME))

    @Test fun sort_length_usesVideoLengthFirst() =
        // 5번은 기록된 길이가 없지만 플레이어가 잰 길이 60초가 있다.
        assertEquals(listOf(5L, 1L, 6L, 3L, 4L, 2L), ids(JobSort.LENGTH, lengths = mapOf(5L to 60_000L)))

    @Test fun sort_status_order() = assertEquals(listOf(3L, 2L, 5L, 4L, 6L, 1L), ids(JobSort.STATUS))

    @Test fun sort_newest_oldest() {
        assertEquals(listOf(6L, 5L, 4L, 3L, 2L, 1L), ids(JobSort.NEWEST))
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L), ids(JobSort.OLDEST))
    }

    @Test fun counts_perTab() = assertEquals(
        mapOf(JobFilter.ALL to 6, JobFilter.RUNNING to 2, JobFilter.DONE to 2, JobFilter.FAILED to 2),
        JobListing.counts(jobs),
    )

    @Test fun burnedOnly_narrowsAnyTab() {
        assertEquals(listOf(6L), JobListing.arrange(jobs, JobSort.NEWEST, JobFilter.DONE, setOf(6L, 3L), emptyMap(), burnedOnly = true).map { it.id })
        assertEquals(listOf(6L, 3L), JobListing.arrange(jobs, JobSort.NEWEST, JobFilter.ALL, setOf(6L, 3L), emptyMap(), burnedOnly = true).map { it.id })
    }

    @Test fun cleanupTargets_byKind() {
        assertEquals(setOf(1L, 6L), JobListing.cleanupTargets(jobs, Cleanup.DONE).map { it.id }.toSet())
        assertEquals(setOf(4L, 5L), JobListing.cleanupTargets(jobs, Cleanup.FAILED).map { it.id }.toSet())
        assertEquals(6, JobListing.cleanupTargets(jobs, Cleanup.ALL).size)
    }
}
