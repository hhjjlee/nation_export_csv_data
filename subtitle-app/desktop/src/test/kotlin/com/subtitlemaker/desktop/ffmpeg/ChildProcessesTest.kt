package com.subtitlemaker.desktop.ffmpeg

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ChildProcessesTest {
    private val sleep = File("/bin/sleep")

    @Test
    fun killAll_endsEveryProcessStartedThroughIt() {
        assumeTrue(sleep.canExecute())
        val a = ChildProcesses.start(ProcessBuilder(sleep.path, "60"))
        val b = ChildProcesses.start(ProcessBuilder(sleep.path, "60"))
        assertTrue(a.isAlive && b.isAlive)
        assertEquals(2, ChildProcesses.liveCount())

        ChildProcesses.killAll()

        assertFalse(a.isAlive)
        assertFalse(b.isAlive)
        assertEquals(0, ChildProcesses.liveCount())
    }

    @Test
    fun processThatEndedByItself_isNotCounted() {
        assumeTrue(sleep.canExecute())
        val p = ChildProcesses.start(ProcessBuilder(sleep.path, "0"))
        assertTrue(p.waitFor(10, TimeUnit.SECONDS))
        assertEquals(0, ChildProcesses.liveCount())
    }
}
