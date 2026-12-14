package com.subtitlemaker.desktop

import java.io.File
import java.io.PrintWriter
import java.io.RandomAccessFile
import java.io.StringWriter
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.time.LocalDateTime

/**
 * 프로그램을 두 개 띄우면 같은 작업 파일을 함께 고치게 되므로 하나만 실행되게 한다.
 * 잠금은 프로그램이 끝나면(비정상 종료 포함) 운영체제가 풀어 준다.
 */
class SingleInstance private constructor(private val file: RandomAccessFile, private val lock: FileLock) : AutoCloseable {
    override fun close() {
        try {
            lock.release()
        } finally {
            file.close()
        }
    }

    companion object {
        /** 잠금을 얻으면 돌려주고, 이미 다른 프로그램이 쥐고 있으면 null. */
        fun acquire(dir: File): SingleInstance? {
            dir.mkdirs()
            val file = RandomAccessFile(File(dir, "app.lock"), "rw")
            val lock = try {
                file.channel.tryLock()
            } catch (_: OverlappingFileLockException) {
                null
            }
            if (lock == null) {
                file.close()
                return null
            }
            return SingleInstance(file, lock)
        }
    }
}

/** 창이 없는 실행(javaw)에서도 원인을 알 수 있게 오류를 파일에 남긴다. 커지면 뒷부분만 남긴다. */
class ErrorLog(val file: File, private val maxBytes: Int = 200_000) {
    @Synchronized
    fun write(where: String, e: Throwable) {
        try {
            file.parentFile?.mkdirs()
            val trace = StringWriter().also { e.printStackTrace(PrintWriter(it)) }
            val newestStart = file.length()
            file.appendText("[${LocalDateTime.now()}] $where\n$trace\n")
            if (file.length() > maxBytes * 2L) {
                // 뒤쪽 maxBytes만 남기되, 방금 쓴 기록은 통째로 두고 줄 경계에서 자른다(한글이 반으로 잘리지 않게).
                val bytes = file.readBytes()
                var cut = minOf(bytes.size - maxBytes, newestStart.toInt())
                if (cut < newestStart) {
                    while (cut < newestStart && bytes[cut] != '\n'.code.toByte()) cut++
                    if (cut < newestStart) cut++
                }
                file.writeBytes(bytes.copyOfRange(cut, bytes.size))
            }
        } catch (_: Exception) {
            // 기록 실패는 프로그램을 멈출 이유가 아니다.
        }
    }
}
