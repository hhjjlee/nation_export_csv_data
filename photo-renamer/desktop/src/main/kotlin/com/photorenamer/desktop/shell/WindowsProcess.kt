package com.photorenamer.desktop.shell

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Shell32Util
import com.sun.jna.win32.StdCallLibrary

/**
 * 이 프로그램이 켜질 때 윈도우가 받은 명령줄을 원래 글자 그대로 읽는다.
 * 자바가 건네주는 실행 인자는 윈도우의 시스템 글자표를 한 번 거쳐 오기 때문에, 그 글자표에 없는 글자
 * (한국어 윈도우에서는 그림 글자와 일부 외국 글자, 영문 윈도우에서는 한글까지)가 물음표로 바뀌어 온다.
 */
object WindowsProcess {
    @Suppress("FunctionName")
    private interface CommandLineApi : StdCallLibrary {
        fun GetCommandLineW(): Pointer?
    }

    /** 명령줄을 윈도우의 방식대로 나눈 것. 첫 번째는 실행 파일이다. 윈도우가 아니거나 읽지 못하면 null. */
    fun commandLineArguments(): List<String>? {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return null
        val line = Native.load("kernel32", CommandLineApi::class.java).GetCommandLineW()?.getWideString(0) ?: return null
        return split(line)
    }

    /** 명령줄 한 줄을 윈도우의 방식대로(따옴표, 빈칸) 나눈다. 윈도우에서만 쓸 수 있다. */
    fun split(commandLine: String): List<String> = Shell32Util.CommandLineToArgv(commandLine).toList()
}

/**
 * 이 실행이 실제로 받은 인자. 윈도우에서 실행 파일(PhotoRenamer.exe)로 떴으면 [javaArgs] 대신 원래 명령줄에서 읽어,
 * 어떤 글자가 든 경로든 온전히 받는다. 그 밖의 경우와, 원래 명령줄을 읽지 못했거나 개수가 맞지 않을 때는 [javaArgs] 그대로다.
 * [native]는 명령줄을 나눈 것(첫 번째는 실행 파일)을 준다.
 */
fun launchArguments(
    javaArgs: List<String>,
    packaged: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows") &&
        !System.getProperty("jpackage.app-path").isNullOrBlank(),
    native: () -> List<String>? = WindowsProcess::commandLineArguments,
): List<String> {
    if (!packaged) return javaArgs
    val all = try {
        native()
    } catch (e: Throwable) {
        // 윈도우의 기능을 부르지 못해도, 자바가 받은 것으로 계속 켜진다.
        null
    } ?: return javaArgs
    val given = all.drop(1)
    return if (given.size == javaArgs.size) given else javaArgs
}
