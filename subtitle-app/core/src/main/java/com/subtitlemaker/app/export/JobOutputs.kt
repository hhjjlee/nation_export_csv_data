package com.subtitlemaker.app.export

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 한 작업에서 만든 것: 자막 파일을 저장한 때, 자막 입힌 동영상을 만든 때와 그 주소, 마지막으로 만들지 못한 때. */
data class JobOutput(
    val srtSavedAt: Long? = null,
    val burnedAt: Long? = null,
    val burnedUri: String? = null,
    val burnFailedAt: Long? = null,
    /** 자막 입힌 동영상을 만든 뒤 원본 동영상을 지운 때. */
    val originalDeletedAt: Long? = null,
    /** 마지막으로 자막 입힌 동영상을 만들지 못한 까닭. */
    val burnFailReason: String? = null,
)

/**
 * 작업마다 자막 파일·자막 입힌 동영상을 만들었는지 기록한다(작업 목록에 표시). 파일에 남겨 앱을 다시 켜도 유지한다.
 * 한 줄에 "작업 번호, 저장한 때, 만든 때, 실패한 때, 주소, 원본 지운 때, 실패 까닭"을 탭으로 나눠 적는다(없으면 -).
 * 예전 버전의 5·6칸짜리 줄도 읽는다.
 */
class JobOutputs(private val file: File) {
    private val lock = Mutex()
    private val _all = MutableStateFlow(load())
    val all: StateFlow<Map<Long, JobOutput>> = _all

    suspend fun srtSaved(jobId: Long, at: Long = System.currentTimeMillis()) = change(jobId) { it.copy(srtSavedAt = at) }

    suspend fun burned(jobId: Long, uri: String, at: Long = System.currentTimeMillis()) =
        change(jobId) { it.copy(burnedAt = at, burnedUri = uri, burnFailedAt = null, burnFailReason = null) }

    suspend fun burnFailed(jobId: Long, reason: String? = null, at: Long = System.currentTimeMillis()) = change(jobId) {
        it.copy(burnFailedAt = at, burnFailReason = reason?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { r -> r.isNotEmpty() && r != "-" })
    }

    suspend fun originalDeleted(jobId: Long, at: Long = System.currentTimeMillis()) = change(jobId) { it.copy(originalDeletedAt = at) }

    /** 작업을 지우거나 자막을 처음부터 다시 만들면 예전 기록은 맞지 않는다. */
    suspend fun forget(jobId: Long) = lock.withLock {
        if (jobId in _all.value) save(_all.value - jobId)
    }

    private suspend fun change(jobId: Long, f: (JobOutput) -> JobOutput) = lock.withLock {
        save(_all.value + (jobId to f(_all.value[jobId] ?: JobOutput())))
    }

    /** 메모리부터 바꾸고 파일에 남긴다. 파일에 못 써도(저장 공간 부족 등) 지금 화면에는 보인다. */
    private suspend fun save(map: Map<Long, JobOutput>) {
        _all.value = map
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.path + ".tmp")
                tmp.writeText(map.entries.joinToString("") { (id, o) -> encode(id, o) })
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            } catch (_: Exception) {
                // 기록은 표시용이라 못 써도 작업에는 지장이 없다.
            }
        }
    }

    private fun encode(id: Long, o: JobOutput): String =
        listOf(id.toString(), o.srtSavedAt.cell(), o.burnedAt.cell(), o.burnFailedAt.cell(), o.burnedUri ?: "-", o.originalDeletedAt.cell(), o.burnFailReason ?: "-").joinToString("\t") + "\n"

    private fun Long?.cell() = this?.toString() ?: "-"

    private fun load(): Map<Long, JobOutput> {
        val lines = runCatching { if (file.isFile) file.readLines() else emptyList() }.getOrDefault(emptyList())
        return lines.mapNotNull { line ->
            val c = line.split('\t')
            if (c.size !in 5..7) return@mapNotNull null
            val id = c[0].toLongOrNull() ?: return@mapNotNull null
            id to JobOutput(
                c[1].toLongOrNull(),
                c[2].toLongOrNull(),
                c[4].takeIf { it != "-" && it.isNotBlank() },
                c[3].toLongOrNull(),
                c.getOrNull(5)?.toLongOrNull(),
                c.getOrNull(6)?.takeIf { it != "-" && it.isNotBlank() },
            )
        }.toMap()
    }
}
