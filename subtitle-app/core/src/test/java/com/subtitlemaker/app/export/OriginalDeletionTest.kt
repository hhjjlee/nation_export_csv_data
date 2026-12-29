package com.subtitlemaker.app.export

import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OriginalDeletionTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun job(stage: Stage = Stage.DONE, source: String = "content://media/external/video/media/1") = Job(
        id = 1, displayName = "v.mp4", sourceUri = source, videoPath = null, durationMs = 1000, stage = stage, progress = 1f,
        errorKind = null, errorMessage = null, language = null, chunkCount = 0, chunksDone = 0, chunkLanguages = emptyList(),
        inputTokens = 0, outputTokens = 0, createdAt = 0,
    )

    private val burned = JobOutput(burnedAt = 10, burnedUri = "content://media/external/video/media/9")

    @Test fun eligible_requiresBurnedVideoToExist() {
        assertFalse(OriginalDeletion.eligible(job(), burned, false))
        assertFalse(OriginalDeletion.eligible(job(), burned, null))
        assertFalse(OriginalDeletion.eligible(job(), null, true))
        assertFalse(OriginalDeletion.eligible(job(), JobOutput(srtSavedAt = 1), true))
    }

    @Test fun eligible_notWhenAlreadyDeleted() = assertFalse(OriginalDeletion.eligible(job(), burned.copy(originalDeletedAt = 5), true))

    @Test fun eligible_notWhenNotDone() = assertFalse(OriginalDeletion.eligible(job(Stage.TRANSLATING), burned, true))

    @Test fun eligible_notWhenSourceIsTheBurnedVideo() =
        assertFalse(OriginalDeletion.eligible(job(source = "content://media/external/video/media/9"), burned, true))

    @Test fun eligible_true() = assertTrue(OriginalDeletion.eligible(job(), burned, true))

    @Test fun kindOf_media() = assertEquals(OriginalKind.MEDIA, OriginalDeletion.kindOf("content://media/external/video/media/1"))

    @Test fun kindOf_documents() {
        assertEquals(OriginalKind.DOCUMENT, OriginalDeletion.kindOf("content://com.android.externalstorage.documents/document/primary%3AMovies%2Fa.mp4"))
        assertEquals(OriginalKind.DOCUMENT, OriginalDeletion.kindOf("content://com.android.providers.media.documents/document/video%3A12"))
        assertEquals(OriginalKind.DOCUMENT, OriginalDeletion.kindOf("content://com.android.providers.downloads.documents/document/33"))
    }

    @Test fun kindOf_file() = assertEquals(OriginalKind.FILE, OriginalDeletion.kindOf("file:///storage/emulated/0/Movies/a.mp4"))

    @Test fun locate_unknownProvider_isByNameAndSize() =
        assertEquals(OriginalKind.BY_NAME_AND_SIZE, OriginalDeletion.kindOf("content://com.alphainventor.filemanager.fileprovider/x"))

    @Test fun pendingDeletes_addRemove_survivesRestart() = runTest {
        val f = File(tmp.root, "pending.txt")
        val p = PendingDeletes(f)
        p.add(1)
        p.add(2)
        p.add(2)
        p.remove(listOf(1L))
        assertEquals(setOf(2L), p.ids.value)
        assertEquals(setOf(2L), PendingDeletes(f).ids.value)
    }
}
