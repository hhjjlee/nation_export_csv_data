package com.subtitlemaker.desktop.pipeline

import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.desktop.store.JsonJobStore
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class JobRunnerTest {
    private val store = JsonJobStore(Files.createTempDirectory("runner").toFile(), io = Dispatchers.Unconfined)

    @Test
    fun runsQueuedJobs_oneAtATime_inOrder() = runTest {
        val ran = mutableListOf<Long>()
        val finished = mutableListOf<Long>()
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val runner = JobRunner(store, scope, pipeline = { id ->
            ran += id
            store.update(id) { it.copy(stage = Stage.DONE) }
        }, onFinished = { finished += it })
        val a = store.create("a", "a")
        val b = store.create("b", "b")
        runner.start()
        scope.advanceUntilIdle()
        assertEquals(listOf(a, b), ran)
        assertEquals(listOf(a, b), finished)

        val c = store.create("c", "c")
        runner.wake()
        scope.advanceUntilIdle()
        assertEquals(listOf(a, b, c), ran)
        scope.cancel()
    }

    @Test
    fun cancel_stopsTheRunningJob_andMovesOn() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val started = CompletableDeferred<Unit>()
        val ran = mutableListOf<Long>()
        val runner = JobRunner(store, scope, pipeline = { id ->
            ran += id
            if (ran.size == 1) {
                started.complete(Unit)
                awaitCancellation()
            }
            store.update(id) { it.copy(stage = Stage.DONE) }
        }, onFinished = {})
        val a = store.create("a", "a")
        val b = store.create("b", "b")
        runner.start()
        scope.testScheduler.runCurrent()
        started.await()
        runner.cancel(a)
        scope.advanceUntilIdle()
        assertEquals(Stage.CANCELLED, store.get(a)!!.stage)
        assertEquals(Stage.DONE, store.get(b)!!.stage)
        assertEquals(listOf(a, b), ran)
        scope.cancel()
    }

    @Test
    fun retry_putsAFailedJobBackInLine() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        var calls = 0
        val runner = JobRunner(store, scope, pipeline = { id ->
            calls++
            store.update(id) { it.copy(stage = if (calls == 1) Stage.FAILED else Stage.DONE) }
        }, onFinished = {})
        val a = store.create("a", "a")
        runner.start()
        scope.advanceUntilIdle()
        assertEquals(Stage.FAILED, store.get(a)!!.stage)
        runner.retry(a)
        scope.advanceUntilIdle()
        assertEquals(Stage.DONE, store.get(a)!!.stage)
        scope.cancel()
    }

    @Test
    fun pipelineCrash_doesNotStopTheQueue() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val runner = JobRunner(store, scope, pipeline = { id ->
            if (store.get(id)!!.displayName == "a") error("뜻밖의 오류")
            store.update(id) { it.copy(stage = Stage.DONE) }
        }, onFinished = {})
        val a = store.create("a", "a")
        val b = store.create("b", "b")
        runner.start()
        scope.advanceUntilIdle()
        assertEquals(Stage.FAILED, store.get(a)!!.stage)
        assertEquals("뜻밖의 오류", store.get(a)!!.errorMessage)
        assertEquals(Stage.DONE, store.get(b)!!.stage)
        scope.cancel()
    }
}
