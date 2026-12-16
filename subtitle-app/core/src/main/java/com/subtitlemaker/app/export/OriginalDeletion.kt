package com.subtitlemaker.app.export

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 원본 주소가 어떤 종류인지: 갤러리를 거쳐 지울 수 있는 방법이 다르다. */
enum class OriginalKind { MEDIA, DOCUMENT, BY_NAME_AND_SIZE, FILE }

/** 자막 입힌 동영상을 만든 뒤 원본 동영상을 지워도 되는지. */
object OriginalDeletion {
    private val DOCUMENT_AUTHORITIES = setOf(
        "com.android.externalstorage.documents",
        "com.android.providers.media.documents",
        "com.android.providers.downloads.documents",
    )

    /** 완성됨 + 자막 입힌 영상 기록 있음 + 갤러리에 실제로 있음(burnedExists == true) + 아직 안 지움 + 원본 ≠ 자막 입힌 영상. */
    fun eligible(job: Job, output: JobOutput?, burnedExists: Boolean?): Boolean =
        job.stage == Stage.DONE &&
            output?.burnedUri != null &&
            burnedExists == true &&
            output.originalDeletedAt == null &&
            job.sourceUri.isNotBlank() &&
            job.sourceUri != output.burnedUri

    /** content://media/… → MEDIA, 안드로이드 문서 제공자 → DOCUMENT, file: → FILE, 그 밖 content:// → BY_NAME_AND_SIZE. */
    fun kindOf(uri: String): OriginalKind {
        if (uri.startsWith("file:")) return OriginalKind.FILE
        val authority = uri.removePrefix("content://").substringBefore('/')
        return when {
            uri.startsWith("content://") && authority == "media" -> OriginalKind.MEDIA
            authority in DOCUMENT_AUTHORITIES -> OriginalKind.DOCUMENT
            else -> OriginalKind.BY_NAME_AND_SIZE
        }
    }
}

/** 앱을 열면 지울 원본(설정의 "자동으로 지우기"). 안드로이드 확인 창은 앱 화면에서만 띄울 수 있어 모아 둔다. */
class PendingDeletes(private val file: File) {
    private val lock = Mutex()
    private val _ids = MutableStateFlow(load())
    val ids: StateFlow<Set<Long>> = _ids

    suspend fun add(id: Long) = lock.withLock { if (id !in _ids.value) save(_ids.value + id) }

    suspend fun remove(ids: Collection<Long>) = lock.withLock { if (ids.any { it in _ids.value }) save(_ids.value - ids.toSet()) }

    private suspend fun save(set: Set<Long>) {
        _ids.value = set
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.path + ".tmp")
                tmp.writeText(set.joinToString("") { "$it\n" })
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            } catch (_: Exception) {
                // 못 써도 이번에 앱을 켜 둔 동안에는 기억한다.
            }
        }
    }

    private fun load(): Set<Long> =
        runCatching { if (file.isFile) file.readLines().mapNotNull { it.trim().toLongOrNull() }.toSet() else emptySet() }.getOrDefault(emptySet())
}
