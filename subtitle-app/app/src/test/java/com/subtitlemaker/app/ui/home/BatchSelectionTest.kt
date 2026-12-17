package com.subtitlemaker.app.ui.home

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import org.junit.Assert.assertEquals
import org.junit.Test

/** 여러 작업을 골라 한꺼번에 할 때, 일마다 해당하는 작업만 고른다. */
class BatchSelectionTest {
    private fun job(id: Long, stage: Stage) = Job(
        id = id, displayName = "v$id", sourceUri = "content://v/$id", videoPath = null, durationMs = 0, stage = stage,
        progress = 0f, errorKind = null, errorMessage = null, language = null, chunkCount = 0, chunksDone = 0,
        chunkLanguages = emptyList(), inputTokens = 0, outputTokens = 0, createdAt = id,
    )

    private val jobs = listOf(job(1, Stage.DONE), job(2, Stage.FAILED), job(3, Stage.CANCELLED), job(4, Stage.TRANSCRIBING), job(5, Stage.DONE))

    @Test fun retryable_isFailedOrCancelled() = assertEquals(listOf(2L, 3L), BatchSelection.retryable(jobs).map { it.id })

    @Test fun exportable_isFinished() = assertEquals(listOf(1L, 5L), BatchSelection.exportable(jobs).map { it.id })

    @Test fun skippedNote_explainsWhatWasLeftOut() {
        assertEquals("", BatchSelection.skippedNote(3, 3, "완성되지 않은"))
        assertEquals(" (완성되지 않은 2개는 뺐어요)", BatchSelection.skippedNote(5, 3, "완성되지 않은"))
    }
}
