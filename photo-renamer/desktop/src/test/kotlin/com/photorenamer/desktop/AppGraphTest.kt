package com.photorenamer.desktop

import com.photorenamer.desktop.testing.testGraph
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppGraphTest {
    @get:Rule val tmp = TemporaryFolder()

    /** 창을 닫을 때: 이름을 바꾸는 중이면 그 일이 끝난 뒤에 끝낸다. */
    @Test fun awaitWork_waitsForRunningWork() = runBlocking {
        val graph = testGraph(tmp.root.toPath())
        try {
            val gate = CompletableDeferred<Unit>()
            var finished = false
            graph.scope.launch {
                gate.await()
                finished = true
            }

            val waiting = async { graph.awaitWork() }
            delay(200)
            assertFalse("일이 남아 있는 동안에는 기다린다", waiting.isCompleted)

            gate.complete(Unit)
            withTimeout(5_000) { waiting.await() }
            assertTrue(finished)
        } finally {
            graph.close()
        }
    }

    @Test fun awaitWork_withNothingRunning_returnsAtOnce() = runBlocking {
        val graph = testGraph(tmp.root.toPath())
        try {
            withTimeout(5_000) { graph.awaitWork() }
        } finally {
            graph.close()
        }
    }
}
