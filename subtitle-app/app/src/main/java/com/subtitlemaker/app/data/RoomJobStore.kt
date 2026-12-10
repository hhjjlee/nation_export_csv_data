package com.subtitlemaker.app.data

import androidx.room.withTransaction
import com.subtitlemaker.app.model.Segment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomJobStore(private val db: AppDatabase) : JobStore {
    private val dao = db.jobDao()

    override suspend fun create(displayName: String, sourceUri: String): Long = dao.insert(
        JobEntity(
            displayName = displayName, sourceUri = sourceUri, videoPath = null, durationMs = 0,
            stage = Stage.QUEUED.name, progress = 0f, errorKind = null, errorMessage = null, language = null,
            chunkCount = 0, chunksDone = 0, chunkLanguages = "", inputTokens = 0, outputTokens = 0,
            createdAt = System.currentTimeMillis(),
        ),
    )

    override suspend fun get(id: Long): Job? = dao.get(id)?.toJob()
    override fun observe(id: Long): Flow<Job?> = dao.observe(id).map { it?.toJob() }
    override fun observeAll(): Flow<List<Job>> = dao.observeAll().map { list -> list.map { it.toJob() } }

    override suspend fun update(id: Long, f: (Job) -> Job) {
        db.withTransaction {
            val current = dao.get(id) ?: return@withTransaction
            dao.update(f(current.toJob()).toEntity())
        }
    }

    override suspend fun appendChunk(id: Long, pieces: List<Segment>, chunksDone: Int, chunkLanguage: String?) {
        db.withTransaction {
            val current = dao.get(id) ?: return@withTransaction
            dao.insertSegments(pieces.map { it.toEntity(id) })
            val job = current.toJob()
            dao.update(job.copy(chunksDone = chunksDone, chunkLanguages = job.chunkLanguages + listOfNotNull(chunkLanguage)).toEntity())
        }
    }

    override suspend fun segments(id: Long): List<Segment> = dao.segments(id).map { it.toSegment() }
    override fun observeSegments(id: Long): Flow<List<Segment>> = dao.observeSegments(id).map { l -> l.map { it.toSegment() } }
    override fun observeSegmentCounts(): Flow<Map<Long, SegmentCount>> =
        dao.observeSegmentCounts().map { rows -> rows.associate { it.jobId to SegmentCount(it.lines, it.untranslated) } }

    override suspend fun setKorean(id: Long, byIndex: Map<Int, String>) {
        if (byIndex.isEmpty()) return
        db.withTransaction { byIndex.forEach { (idx, ko) -> dao.setKorean(id, idx, ko) } }
    }

    override suspend fun replaceSegments(id: Long, segments: List<Segment>) {
        db.withTransaction {
            dao.deleteSegments(id)
            dao.insertSegments(segments.map { it.toEntity(id) })
        }
    }

    override suspend fun delete(id: Long) {
        db.withTransaction {
            dao.deleteSegments(id)
            dao.deleteJob(id)
        }
    }
}

private fun <T : Enum<T>> enumOr(values: Array<T>, name: String?, fallback: T?): T? =
    values.firstOrNull { it.name == name } ?: fallback

internal fun JobEntity.toJob() = Job(
    id = id, displayName = displayName, sourceUri = sourceUri, videoPath = videoPath, durationMs = durationMs,
    stage = enumOr(Stage.entries.toTypedArray(), stage, Stage.FAILED)!!,
    progress = progress,
    errorKind = enumOr(ErrorKind.entries.toTypedArray(), errorKind, null),
    errorMessage = errorMessage, language = language, chunkCount = chunkCount, chunksDone = chunksDone,
    chunkLanguages = chunkLanguages.split(',').filter { it.isNotBlank() },
    inputTokens = inputTokens, outputTokens = outputTokens, createdAt = createdAt,
)

internal fun Job.toEntity() = JobEntity(
    id = id, displayName = displayName, sourceUri = sourceUri, videoPath = videoPath, durationMs = durationMs,
    stage = stage.name, progress = progress, errorKind = errorKind?.name, errorMessage = errorMessage,
    language = language, chunkCount = chunkCount, chunksDone = chunksDone,
    chunkLanguages = chunkLanguages.joinToString(","), inputTokens = inputTokens, outputTokens = outputTokens,
    createdAt = createdAt,
)

private fun SegmentEntity.toSegment() = Segment(idx, startMs, endMs, source, korean)
private fun Segment.toEntity(jobId: Long) = SegmentEntity(jobId, index, startMs, endMs, source, korean)
