package com.subtitlemaker.app.export

import com.subtitlemaker.app.edit.VideoEdit
import com.subtitlemaker.app.model.SubtitleMode
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 만들어 달라고 맡긴 동영상 하나. [edit]가 있으면 편집한 동영상, 없으면 자막 입힌 동영상. */
data class BurnInRequest(val jobId: Long, val mode: SubtitleMode, val edit: VideoEdit? = null)

/**
 * 한 작업의 동영상 만들기 상태: 만드는 중이면 [progress], 기다리는 중이면 앞에 [ahead]개.
 * [edit]: 자막 입힌 동영상이 아니라 편집한 동영상을 만드는 것이다.
 */
data class BurnInState(val running: Boolean, val progress: Float, val ahead: Int, val edit: Boolean = false) {
    fun text(): String {
        val what = if (edit) "편집한 동영상" else "자막 입힌 동영상"
        return when {
            running -> "$what 만드는 중 · ${(progress * 100).toInt()}%"
            ahead <= 0 -> "$what: 곧 시작해요"
            else -> "$what: 앞의 ${ahead}개를 만든 뒤 시작해요"
        }
    }
}

/** 화면에 알릴 결과 한 줄(어느 작업의 동영상인지와 문구). */
data class BurnInEvent(val jobId: Long, val message: String)

/**
 * 자막 입힌 동영상 만들기 대기열. 맡긴 순서대로 하나씩 백그라운드에서 만든다. 파일에 남겨 두므로 앱이 꺼졌다 켜져도
 * 이어서 한다. 한 작업은 한 번만 들어간다(만드는 중에 또 누르면 무시).
 */
class BurnInQueue(private val file: File) {
    private val lock = Mutex()
    private val _requests = MutableStateFlow(load())
    val requests: StateFlow<List<BurnInRequest>> = _requests

    /** 지금 만드는 작업과 진행률(0~1). 같은 앱 프로세스 안에서만 쓴다. */
    val progress = MutableStateFlow<Pair<Long, Float>?>(null)

    /** 끝나거나 실패했을 때 열려 있는 화면에 알릴 말. */
    val events = MutableSharedFlow<BurnInEvent>(extraBufferCapacity = 16)

    /** 대기열 끝에 넣는다. 이미 있으면 false. [edit]를 주면 그 설정대로 편집한 동영상을 만든다. */
    suspend fun add(jobId: Long, mode: SubtitleMode, edit: VideoEdit? = null): Boolean = lock.withLock {
        if (_requests.value.any { it.jobId == jobId }) return false
        save(_requests.value + BurnInRequest(jobId, mode, edit))
        true
    }

    suspend fun remove(jobId: Long) = lock.withLock {
        if (_requests.value.any { it.jobId == jobId }) save(_requests.value.filterNot { it.jobId == jobId })
    }

    fun peek(): BurnInRequest? = _requests.value.firstOrNull()

    /** [jobId] 앞에 먼저 만들 동영상 수. 대기열에 없으면 null. */
    fun ahead(jobId: Long): Int? = _requests.value.indexOfFirst { it.jobId == jobId }.takeIf { it >= 0 }

    companion object {
        private const val EDIT_MARK = "edit:"

        /** [jobId]의 상태. 대기열에 없으면 null. [progress]는 지금 만드는 작업과 진행률. */
        fun stateOf(jobId: Long, requests: List<BurnInRequest>, progress: Pair<Long, Float>?): BurnInState? {
            val ahead = requests.indexOfFirst { it.jobId == jobId }
            if (ahead < 0) return null
            val edit = requests[ahead].edit != null
            return if (progress?.first == jobId) BurnInState(true, progress.second, 0, edit) else BurnInState(false, 0f, ahead, edit)
        }
    }

    /**
     * 대기열을 바꾸고 파일에도 남긴다. 파일에 못 쓰더라도(저장 공간 부족 등) 지금 실행 중인 앱의 대기열은 바뀐다:
     * 끝난 동영상이 빠지지 않아 같은 것을 되풀이해 만드는 일이 없게. 앱이 꺼지기 전까지는 그대로 이어진다.
     */
    private suspend fun save(list: List<BurnInRequest>) {
        _requests.value = list
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching {
                if (list.isEmpty()) {
                    file.delete()
                    return@runCatching
                }
                file.parentFile?.mkdirs()
                val tmp = File(file.path + ".tmp")
                // 한 줄: 작업 번호, 자막 종류, (편집이면) "edit:" + 편집 설정.
                tmp.writeText(list.joinToString("") { "${it.jobId} ${it.mode.name}${it.edit?.let { e -> " $EDIT_MARK${e.encode()}" }.orEmpty()}\n" })
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            }
        }
    }

    private fun load(): List<BurnInRequest> {
        val lines = runCatching { if (file.isFile) file.readLines() else emptyList() }.getOrDefault(emptyList())
        return lines.mapNotNull { line ->
            val parts = line.trim().split(' ')
            val id = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            val mode = SubtitleMode.entries.firstOrNull { it.name == parts.getOrNull(1) } ?: return@mapNotNull null
            val edit = parts.getOrNull(2)?.takeIf { it.startsWith(EDIT_MARK) }?.let { VideoEdit.decode(it.removePrefix(EDIT_MARK)) }
            BurnInRequest(id, mode, edit)
        }.distinctBy { it.jobId }
    }
}
