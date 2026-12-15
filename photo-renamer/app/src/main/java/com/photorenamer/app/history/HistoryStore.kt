package com.photorenamer.app.history

import kotlinx.coroutines.flow.Flow

enum class RecordState {
    /** 새 이름으로 바뀐 상태. */
    RENAMED,

    /** 원래 이름으로 되돌린 상태. */
    REVERTED,

    /** 되돌리려 했지만 파일을 찾을 수 없었다. */
    MISSING,

    /**
     * 이름을 바꾼 것이 아니라 새 이름의 사본을 저장했다(다른 앱에서 넘겨받았는데 갤러리에 원본이 없던 사진).
     * 원래 사진은 바뀐 것이 없어 되돌릴 것이 없다. 이때 기록의 uri는 저장된 사본, oldName은 넘겨받은 이름이다.
     */
    COPIED,
}

/** 이름을 바꾼 기록 한 건. [batchId]가 같으면 한 번에 바꾼 묶음이다. */
data class RenameRecord(
    val id: Long = 0,
    val batchId: Long,
    val uri: String,
    val oldName: String,
    val newName: String,
    val renamedAt: Long,
    val state: RecordState = RecordState.RENAMED,
)

interface HistoryStore {
    /** 모든 기록, 최신순. */
    fun observeAll(): Flow<List<RenameRecord>>

    suspend fun add(record: RenameRecord): Long

    suspend fun setState(id: Long, state: RecordState)

    suspend fun clear()
}
