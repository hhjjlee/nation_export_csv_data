package com.subtitlemaker.app.export

import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 작업마다 자막 파일을 저장했는지, 자막 입힌 동영상을 만들었는지 기록한다(작업 목록에 표시). */
class JobOutputsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun records_surviveRestart() = runTest {
        val f = File(tmp.root, "outputs.txt")
        val o = JobOutputs(f)
        o.srtSaved(1, at = 100)
        o.burned(1, "content://media/external/video/media/7", at = 200)
        o.burnFailed(2, at = 300)
        val back = JobOutputs(f).all.value
        assertEquals(JobOutput(srtSavedAt = 100, burnedAt = 200, burnedUri = "content://media/external/video/media/7"), back[1])
        assertEquals(JobOutput(burnFailedAt = 300), back[2])
    }

    @Test fun burnedAfterFailure_clearsFailure() = runTest {
        val o = JobOutputs(File(tmp.root, "o.txt"))
        o.burnFailed(1, at = 100)
        o.burned(1, "content://m/1", at = 200)
        assertNull(o.all.value[1]!!.burnFailedAt)
    }

    // 자막을 처음부터 다시 만들거나 작업을 지우면, 예전 기록은 맞지 않으므로 지운다.
    @Test fun forget_removesTheJob() = runTest {
        val f = File(tmp.root, "o.txt")
        val o = JobOutputs(f)
        o.srtSaved(1, at = 1)
        o.srtSaved(2, at = 2)
        o.forget(1)
        assertEquals(setOf(2L), JobOutputs(f).all.value.keys)
    }

    @Test fun brokenLines_areIgnored() {
        val f = File(tmp.root, "o.txt")
        f.writeText("garbage\n3\t10\t-\t-\t-\n\tx\n")
        assertEquals(mapOf(3L to JobOutput(srtSavedAt = 10)), JobOutputs(f).all.value)
    }

    // 저장 공간이 없어 파일에 못 써도, 지금 화면에는 바로 보인다.
    @Test fun unwritableFile_stillUpdatesMemory() = runTest {
        val o = JobOutputs(tmp.newFolder("not-a-file"))
        o.srtSaved(1, at = 5)
        assertEquals(5L, o.all.value[1]!!.srtSavedAt)
    }

    @Test fun originalDeleted_persists() = runTest {
        val f = File(tmp.root, "od.txt")
        val o = JobOutputs(f)
        o.burned(1, "content://media/external/video/media/7", at = 200)
        o.originalDeleted(1, at = 300)
        assertEquals(300L, JobOutputs(f).all.value[1]!!.originalDeletedAt)
        assertEquals("content://media/external/video/media/7", JobOutputs(f).all.value[1]!!.burnedUri)
    }

    // 예전 버전이 남긴 5칸짜리 기록도 그대로 읽는다(작업 표시가 사라지지 않게).
    @Test fun oldFiveColumnLines_stillLoad() {
        val f = File(tmp.root, "old.txt")
        f.writeText("1\t100\t200\t-\tcontent://m/7\n2\t-\t-\t300\t-\n")
        val back = JobOutputs(f).all.value
        assertEquals(JobOutput(srtSavedAt = 100, burnedAt = 200, burnedUri = "content://m/7"), back[1])
        assertEquals(JobOutput(burnFailedAt = 300), back[2])
    }

    @Test fun burnFailReason_persists_andIsCleanedOfTabsAndNewlines() = runTest {
        val f = File(tmp.root, "o.txt")
        JobOutputs(f).burnFailed(3, reason = "디코더 실패\t(코드)\n둘째 줄", at = 500)
        val back = JobOutputs(f).all.value[3]!!
        assertEquals(500L, back.burnFailedAt)
        assertEquals("디코더 실패 (코드) 둘째 줄", back.burnFailReason)
    }

    @Test fun burnedAfterFailure_clearsReason() = runTest {
        val o = JobOutputs(File(tmp.root, "o.txt"))
        o.burnFailed(1, reason = "x", at = 100)
        o.burned(1, "content://m/1", at = 200)
        assertNull(o.all.value[1]!!.burnFailReason)
    }

    @Test fun sixColumnLines_loadWithoutReason() {
        val f = File(tmp.root, "o.txt").apply { writeText("4\t-\t-\t300\t-\t-\n") }
        val back = JobOutputs(f).all.value[4]!!
        assertEquals(300L, back.burnFailedAt)
        assertNull(back.burnFailReason)
    }
}
