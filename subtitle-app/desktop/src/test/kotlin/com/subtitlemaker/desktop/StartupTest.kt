package com.subtitlemaker.desktop

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupTest {
    private val root: File = Files.createTempDirectory("startup 시작").toFile()

    @Test
    fun secondCopy_cannotTakeTheLock_untilTheFirstReleasesIt() {
        val first = SingleInstance.acquire(root)
        assertNotNull(first)
        assertNull(SingleInstance.acquire(root))
        first!!.close()
        val again = SingleInstance.acquire(root)
        assertNotNull(again)
        again!!.close()
    }

    @Test
    fun errorLog_appendsTheStackTrace_andKeepsTheFileSmall() {
        val log = ErrorLog(File(root, "오류 기록.txt"), maxBytes = 4000)
        log.write("작업 중", IllegalStateException("깨진 상태"))
        val text = File(root, "오류 기록.txt").readText()
        assertTrue(text.contains("작업 중"))
        assertTrue(text.contains("IllegalStateException: 깨진 상태"))
        repeat(50) { log.write("반복 $it", RuntimeException("x".repeat(200))) }
        assertTrue(File(root, "오류 기록.txt").length() <= 8000)
        assertTrue(File(root, "오류 기록.txt").readText().contains("반복 49"))
    }
}
