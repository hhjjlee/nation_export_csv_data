package com.photorenamer.desktop.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test

class WindowsProcessTest {
    private val onWindows = System.getProperty("os.name").startsWith("Windows")
    private val exe = "C:\\프로그램\\PhotoRenamer.exe"

    @Test fun packaged_readsTheOriginalCommandLine_soNamesOutsideTheCodePageSurvive() {
        // 영문 윈도우에서 자바가 받는 모양: 글자표에 없는 글자가 모두 물음표가 되어 온다.
        val broken = listOf("C:\\?? ??\\?? ?? ??.jpg")
        val original = listOf(exe, "C:\\여행 사진\\바다 🌊 첫날.jpg")

        val args = launchArguments(broken, packaged = true, native = { original })

        assertEquals(listOf("C:\\여행 사진\\바다 🌊 첫날.jpg"), args)
    }

    @Test fun notPackaged_keepsWhatJavaReceived_withoutReadingTheCommandLine() {
        var asked = 0
        val given = listOf("a.jpg")

        val args = launchArguments(given, packaged = false, native = { asked++; listOf(exe, "b.jpg") })

        assertEquals(given, args)
        assertEquals(0, asked)
    }

    @Test fun whenTheCountsDiffer_keepsWhatJavaReceived() {
        // 실행 파일이 아니라 자바로 직접 켠 경우: 원래 명령줄에는 자바의 옵션까지 들어 있어, 어디부터가 받은 것인지 알 수 없다.
        val given = listOf("a.jpg")

        val args = launchArguments(given, packaged = true, native = { listOf("java.exe", "-cp", "x.jar", "MainKt", "a.jpg") })

        assertEquals(given, args)
    }

    @Test fun whenTheCommandLineCannotBeRead_keepsWhatJavaReceived() {
        val given = listOf("a.jpg")

        assertEquals(given, launchArguments(given, packaged = true, native = { null }))
        assertEquals(given, launchArguments(given, packaged = true, native = { throw UnsatisfiedLinkError("읽을 수 없음") }))
    }

    @Test fun packaged_withoutArguments_staysEmpty() {
        assertEquals(emptyList<String>(), launchArguments(emptyList(), packaged = true, native = { listOf(exe) }))
    }

    @Test fun commandLine_onWindows_startsWithTheRunningProgram() {
        assumeTrue(onWindows)

        val all = WindowsProcess.commandLineArguments()

        assertNotNull(all)
        // 테스트는 자바로 돈다.
        assertTrue(all.toString(), all!!.first().contains("java", ignoreCase = true))
    }

    @Test fun split_onWindows_keepsSpacesHangulAndEmoji() {
        assumeTrue(onWindows)

        val parts = WindowsProcess.split("\"$exe\" \"C:\\여행 사진\\바다 🌊 첫날.jpg\" 그냥.jpg")

        assertEquals(listOf(exe, "C:\\여행 사진\\바다 🌊 첫날.jpg", "그냥.jpg"), parts)
    }

    @Test fun commandLine_onOtherSystems_isNotAvailable() {
        assumeFalse(onWindows)

        assertNull(WindowsProcess.commandLineArguments())
    }
}
