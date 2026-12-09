package com.subtitlemaker.app.export

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 백그라운드 내보내기 한 번: 성공·실패·사용자 취소는 결과로 돌려주고, 작업자 자체가 멈출 때만 다시 던진다. */
class RunCancellableTest {
    @Test fun success_returnsValue() = runTest {
        assertEquals(ExportOutcome.Done("ok"), runCancellable(cancelled = { awaitCancellation() }) { "ok" })
    }

    @Test fun failure_isReported_notThrown() = runTest {
        // 실패한 동영상은 대기열에서 빼고 실패를 알려야 하므로, 예외가 밖으로 새면 안 된다.
        val outcome = runCancellable(cancelled = { awaitCancellation() }) { throw IOException("변환 실패") }
        assertEquals(ExportOutcome.Failed("변환 실패"), outcome)
    }

    @Test fun userCancel_stopsWork_andReportsCancelled() = runTest {
        val gate = CompletableDeferred<Unit>()
        var stopped = false
        val outcome = runCancellable(cancelled = { gate.await() }) {
            gate.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                stopped = true
            }
        }
        assertEquals(ExportOutcome.Cancelled, outcome)
        assertTrue(stopped)
    }

    @Test fun workerStop_isRethrown_soTheRequestStaysQueued() = runTest {
        var returned = false
        val worker = launch {
            runCancellable(cancelled = { awaitCancellation() }) { awaitCancellation() }
            returned = true
        }
        yield()
        worker.cancelAndJoin()
        assertFalse(returned)
    }
}
