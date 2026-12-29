package com.subtitlemaker.desktop.burn

import com.subtitlemaker.app.export.BurnInQueue
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.desktop.store.JsonJobStore
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BurnInServiceTest {
    private val dir: File = Files.createTempDirectory("burnq").toFile()
    private val store = JsonJobStore(File(dir, "jobs"), io = Dispatchers.Unconfined)
    private val queue = BurnInQueue(File(dir, "q.txt"))

    /** 실제 스레드에서 도는 대기열이 [ok] 상태가 될 때까지 기다린다(5초 안). */
    private suspend fun eventually(ok: () -> Boolean) = withTimeout(5000) {
        while (!ok()) delay(10)
    }

    @Test
    fun makesQueuedVideosInOrder_andReportsEachOne() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val made = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, SubtitleMode>>())
        val a = store.create("a.mp4", File(dir, "a.mp4").path)
        val b = store.create("b.mp4", File(dir, "b.mp4").path)
        store.replaceSegments(a, listOf(Segment(0, 0, 1000, "x")))
        store.replaceSegments(b, listOf(Segment(0, 0, 1000, "y")))
        val service = BurnInService(queue, store, scope) { job, _, mode, progress ->
            made += job.id to mode
            progress(0.5f)
            File(dir, "${job.id}.sub.mp4")
        }
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        val collector = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { service.events.collect { events += it.message } }
        service.start()
        service.add(a, SubtitleMode.KOREAN)
        service.add(b, SubtitleMode.DUAL)
        eventually { queue.requests.value.isEmpty() && events.size == 2 }
        assertEquals(listOf(a to SubtitleMode.KOREAN, b to SubtitleMode.DUAL), made)
        assertEquals(emptyList<Any>(), queue.requests.value)
        assertEquals(2, events.count { it.contains("만들었어요") })
        assertEquals(File(dir, "$b.sub.mp4"), service.made.value[b])
        collector.cancel()
        scope.cancel()
    }

    @Test
    fun failure_isReported_andTheQueueGoesOn() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val a = store.create("a.mp4", "a.mp4")
        val b = store.create("b.mp4", "b.mp4")
        listOf(a, b).forEach { store.replaceSegments(it, listOf(Segment(0, 0, 1000, "x"))) }
        val service = BurnInService(queue, store, scope) { job, _, _, _ ->
            if (job.id == a) throw IOException("디스크가 꽉 찼어요")
            File(dir, "ok.mp4")
        }
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        val collector = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { service.events.collect { events += it.message } }
        service.start()
        service.add(a, SubtitleMode.KOREAN)
        service.add(b, SubtitleMode.KOREAN)
        eventually { queue.requests.value.isEmpty() && events.size == 2 }
        assertTrue(events.toString(), events.any { it.contains("디스크가 꽉 찼어요") })
        assertTrue(events.any { it.contains("만들었어요") })
        assertNull(service.made.value[a])
        collector.cancel()
        scope.cancel()
    }

    @Test
    fun cancel_stopsTheVideoBeingMade() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val a = store.create("a.mp4", "a.mp4")
        store.replaceSegments(a, listOf(Segment(0, 0, 1000, "x")))
        val started = CompletableDeferred<Unit>()
        val service = BurnInService(queue, store, scope) { _, _, _, _ ->
            started.complete(Unit)
            awaitCancellation()
        }
        service.start()
        service.add(a, SubtitleMode.KOREAN)
        started.await()
        service.cancel(a)
        eventually { queue.requests.value.isEmpty() && queue.progress.value == null }
        assertEquals(emptyList<Any>(), queue.requests.value)
        assertNull(queue.progress.value)
        scope.cancel()
    }
}
