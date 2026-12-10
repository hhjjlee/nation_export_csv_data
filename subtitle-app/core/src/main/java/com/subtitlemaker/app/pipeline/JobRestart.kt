package com.subtitlemaker.app.pipeline

import com.subtitlemaker.app.data.JobStore
import com.subtitlemaker.app.data.Stage
import java.io.File

/** 끝난 작업을 처음부터 다시 만든다(예: 예전 버전에서 소리가 잘린 채 받아써진 작업). */
object JobRestart {
    /**
     * 받아쓰기·번역 결과와 진행 기록을 지우고 대기 상태로 돌린다. 동영상 사본은 남아 있으면 그대로 쓰고,
     * 없으면 원본에서 다시 복사하게 한다. PCM 삭제와 실행 예약은 부르는 쪽이 한다.
     */
    suspend fun restart(store: JobStore, id: Long) {
        store.replaceSegments(id, emptyList())
        store.update(id) {
            it.copy(
                videoPath = it.videoPath?.takeIf { p -> File(p).isFile },
                durationMs = 0,
                stage = Stage.QUEUED,
                progress = 0f,
                errorKind = null,
                errorMessage = null,
                language = null,
                chunkCount = 0,
                chunksDone = 0,
                chunkLanguages = emptyList(),
                inputTokens = 0,
                outputTokens = 0,
            )
        }
    }
}
