package com.subtitlemaker.desktop.store

import com.subtitlemaker.app.data.ErrorKind
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.JobStore
import com.subtitlemaker.app.data.SegmentCount
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.model.Segment
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 작업과 자막을 폴더 안 JSON 파일에 저장한다(작업마다 `<id>.job.json`, `<id>.segs.json`).
 * 진행률처럼 자주 바뀌는 작업 정보와 큰 자막 목록을 따로 써서, 진행률을 바꿀 때 자막을 다시 쓰지 않는다.
 * 모든 내용은 메모리에도 들고 있어 화면이 바로 따라온다. 망가진 파일은 건너뛴다.
 */
class JsonJobStore(
    private val dir: File,
    /** 파일을 쓰는 곳. 테스트에서는 그 자리에서 쓰도록 바꾼다. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : JobStore {
    private val lock = Mutex()
    private val jobs = MutableStateFlow<Map<Long, Job>>(emptyMap())
    private val segs = MutableStateFlow<Map<Long, List<Segment>>>(emptyMap())

    /** 이번 실행에서 발급한 가장 큰 작업 번호. 가장 최근 작업을 지운 뒤 만들어도 번호가 겹치지 않게 한다. */
    @Volatile
    private var highestId = 0L

    init {
        dir.mkdirs()
        val loaded = dir.listFiles { f -> f.name.endsWith(JOB_SUFFIX) }.orEmpty().mapNotNull { f ->
            try {
                JSON.decodeFromString(StoredJob.serializer(), f.readText()).toJob()
            } catch (_: Exception) {
                null
            }
        }
        jobs.value = loaded.associateBy { it.id }
        highestId = loaded.maxOfOrNull { it.id } ?: 0L
        segs.value = loaded.associate { job ->
            val list = try {
                File(dir, "${job.id}$SEGS_SUFFIX").takeIf { it.isFile }
                    ?.let { JSON.decodeFromString(StoredSegments.serializer(), it.readText()).items.map(StoredSegment::toSegment) }
            } catch (_: Exception) {
                null
            }
            job.id to list.orEmpty()
        }
    }

    override suspend fun create(displayName: String, sourceUri: String): Long = lock.withLock {
        val id = maxOf(jobs.value.keys.maxOrNull() ?: 0L, highestId) + 1
        highestId = id
        val job = Job(
            id = id, displayName = displayName, sourceUri = sourceUri, videoPath = null, durationMs = 0, stage = Stage.QUEUED,
            progress = 0f, errorKind = null, errorMessage = null, language = null, chunkCount = 0, chunksDone = 0,
            chunkLanguages = emptyList(), inputTokens = 0, outputTokens = 0, createdAt = System.currentTimeMillis(),
        )
        putJob(job)
        putSegments(id, emptyList())
        id
    }

    override suspend fun get(id: Long): Job? = jobs.value[id]

    override fun observe(id: Long): Flow<Job?> = jobs.map { it[id] }.distinctUntilChanged()

    override fun observeAll(): Flow<List<Job>> = jobs.map { all -> all.values.sortedWith(compareByDescending<Job> { it.createdAt }.thenByDescending { it.id }) }

    override suspend fun update(id: Long, f: (Job) -> Job) = lock.withLock {
        val old = jobs.value[id] ?: return@withLock
        val new = f(old)
        if (new != old) putJob(new.copy(id = id))
    }

    override suspend fun appendChunk(id: Long, pieces: List<Segment>, chunksDone: Int, chunkLanguage: String?) = lock.withLock {
        val job = jobs.value[id] ?: return@withLock
        putSegments(id, segs.value[id].orEmpty() + pieces)
        putJob(job.copy(chunksDone = chunksDone, chunkLanguages = job.chunkLanguages + listOfNotNull(chunkLanguage)))
    }

    override suspend fun segments(id: Long): List<Segment> = segs.value[id].orEmpty()

    override fun observeSegments(id: Long): Flow<List<Segment>> = segs.map { it[id].orEmpty() }.distinctUntilChanged()

    override fun observeSegmentCounts(): Flow<Map<Long, SegmentCount>> = segs.map { all ->
        all.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> SegmentCount(list.size, list.count { it.korean == null }) }
    }.distinctUntilChanged()

    override suspend fun setKorean(id: Long, byIndex: Map<Int, String>) = lock.withLock {
        if (id !in jobs.value) return@withLock
        putSegments(id, segs.value[id].orEmpty().map { s -> byIndex[s.index]?.let { s.copy(korean = it) } ?: s })
    }

    override suspend fun replaceSegments(id: Long, segments: List<Segment>) = lock.withLock {
        if (id !in jobs.value) return@withLock
        putSegments(id, segments)
    }

    override suspend fun delete(id: Long) = lock.withLock {
        jobs.value = jobs.value - id
        segs.value = segs.value - id
        withContext(NonCancellable + io) {
            File(dir, "$id$JOB_SUFFIX").delete()
            File(dir, "$id$SEGS_SUFFIX").delete()
        }
        Unit
    }

    private suspend fun putJob(job: Job) {
        jobs.value = jobs.value + (job.id to job)
        write(File(dir, "${job.id}$JOB_SUFFIX"), JSON.encodeToString(StoredJob.serializer(), StoredJob.of(job)))
    }

    private suspend fun putSegments(id: Long, list: List<Segment>) {
        segs.value = segs.value + (id to list)
        write(File(dir, "$id$SEGS_SUFFIX"), JSON.encodeToString(StoredSegments.serializer(), StoredSegments(list.map(StoredSegment::of))))
    }

    /**
     * 다 쓴 뒤 이름을 바꿔, 쓰다가 꺼져도 반쯤 쓴 파일이 남지 않게 한다. Windows에서는 백신·탐색기가 파일을 잠깐 쥐고 있어
     * 이름 바꾸기가 한 번 실패할 수 있어, 몇 번 짧게 다시 해 본다. 그래도 못 쓰면 이번 실행 동안은 메모리 값으로 이어 간다.
     */
    private suspend fun write(file: File, text: String) = withContext(NonCancellable + io) {
        val tmp = File(file.path + ".tmp")
        repeat(RETRIES) { attempt ->
            try {
                tmp.writeText(text)
                try {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                return@withContext
            } catch (_: IOException) {
                if (attempt < RETRIES - 1) Thread.sleep(RETRY_PAUSE_MS)
            }
        }
    }

    private companion object {
        const val JOB_SUFFIX = ".job.json"
        const val SEGS_SUFFIX = ".segs.json"
        const val RETRIES = 4
        const val RETRY_PAUSE_MS = 60L
        val JSON = Json { ignoreUnknownKeys = true }
    }
}

@Serializable
private data class StoredJob(
    val id: Long,
    val displayName: String,
    val sourceUri: String,
    val videoPath: String? = null,
    val durationMs: Long = 0,
    val stage: String = "QUEUED",
    val progress: Float = 0f,
    val errorKind: String? = null,
    val errorMessage: String? = null,
    val language: String? = null,
    val chunkCount: Int = 0,
    val chunksDone: Int = 0,
    val chunkLanguages: List<String> = emptyList(),
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val createdAt: Long = 0,
) {
    fun toJob() = Job(
        id = id, displayName = displayName, sourceUri = sourceUri, videoPath = videoPath, durationMs = durationMs,
        stage = Stage.entries.firstOrNull { it.name == stage } ?: Stage.QUEUED, progress = progress,
        errorKind = errorKind?.let { k -> ErrorKind.entries.firstOrNull { it.name == k } ?: ErrorKind.UNKNOWN },
        errorMessage = errorMessage, language = language, chunkCount = chunkCount, chunksDone = chunksDone,
        chunkLanguages = chunkLanguages, inputTokens = inputTokens, outputTokens = outputTokens, createdAt = createdAt,
    )

    companion object {
        fun of(j: Job) = StoredJob(
            j.id, j.displayName, j.sourceUri, j.videoPath, j.durationMs, j.stage.name, j.progress, j.errorKind?.name, j.errorMessage,
            j.language, j.chunkCount, j.chunksDone, j.chunkLanguages, j.inputTokens, j.outputTokens, j.createdAt,
        )
    }
}

@Serializable
private data class StoredSegment(val i: Int, val s: Long, val e: Long, val src: String, val ko: String? = null) {
    fun toSegment() = Segment(i, s, e, src, ko)

    companion object {
        fun of(x: Segment) = StoredSegment(x.index, x.startMs, x.endMs, x.source, x.korean)
    }
}

@Serializable
private data class StoredSegments(val items: List<StoredSegment>)
