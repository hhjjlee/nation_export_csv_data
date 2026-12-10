package com.subtitlemaker.app.data

import com.subtitlemaker.app.model.Segment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** 테스트용 JobStore. 메모리에만 둔다. */
class InMemoryJobStore : JobStore {
    private val jobs = MutableStateFlow<Map<Long, Job>>(emptyMap())
    private val segs = MutableStateFlow<Map<Long, List<Segment>>>(emptyMap())
    private var nextId = 1L

    override suspend fun create(displayName: String, sourceUri: String): Long {
        val id = nextId++
        val job = Job(
            id = id, displayName = displayName, sourceUri = sourceUri, videoPath = null, durationMs = 0,
            stage = Stage.QUEUED, progress = 0f, errorKind = null, errorMessage = null, language = null,
            chunkCount = 0, chunksDone = 0, chunkLanguages = emptyList(), inputTokens = 0, outputTokens = 0,
            createdAt = id,
        )
        jobs.update { it + (id to job) }
        return id
    }

    override suspend fun get(id: Long): Job? = jobs.value[id]
    override fun observe(id: Long): Flow<Job?> = jobs.map { it[id] }
    override fun observeAll(): Flow<List<Job>> = jobs.map { m -> m.values.sortedByDescending { it.createdAt } }

    override suspend fun update(id: Long, f: (Job) -> Job) {
        jobs.update { m -> m[id]?.let { m + (id to f(it)) } ?: m }
    }

    override suspend fun appendChunk(id: Long, pieces: List<Segment>, chunksDone: Int, chunkLanguage: String?) {
        segs.update { m -> m + (id to (m[id].orEmpty() + pieces)) }
        update(id) { it.copy(chunksDone = chunksDone, chunkLanguages = it.chunkLanguages + listOfNotNull(chunkLanguage)) }
    }

    override suspend fun segments(id: Long): List<Segment> = segs.value[id].orEmpty().sortedBy { it.index }
    override fun observeSegments(id: Long): Flow<List<Segment>> = segs.map { m -> m[id].orEmpty().sortedBy { it.index } }
    override fun observeSegmentCounts(): Flow<Map<Long, SegmentCount>> = segs.map { m ->
        m.filterValues { it.isNotEmpty() }.mapValues { (_, l) -> SegmentCount(l.size, l.count { it.korean.isNullOrBlank() }) }
    }

    override suspend fun setKorean(id: Long, byIndex: Map<Int, String>) {
        segs.update { m -> m + (id to m[id].orEmpty().map { s -> byIndex[s.index]?.let { s.copy(korean = it) } ?: s }) }
    }

    override suspend fun replaceSegments(id: Long, segments: List<Segment>) {
        segs.update { it + (id to segments) }
    }

    override suspend fun delete(id: Long) {
        jobs.update { it - id }
        segs.update { it - id }
    }
}
