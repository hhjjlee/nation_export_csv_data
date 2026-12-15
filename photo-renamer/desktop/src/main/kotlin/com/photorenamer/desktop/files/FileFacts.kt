package com.photorenamer.desktop.files

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/**
 * 파일의 내용을 열지 않고 알 수 있는 것.
 * [createdMs]와 [size]는 이름이 바뀌어도 그대로라서, 그 파일을 다시 알아보는 표시로 쓴다.
 * [onlineOnly]는 내용이 PC에 없고 클라우드(OneDrive 등)에만 있는 파일이라는 뜻이다. 내용을 읽으면 내려받기가 시작된다.
 */
data class FileFacts(val createdMs: Long, val size: Long, val modifiedMs: Long, val onlineOnly: Boolean = false)

/** 보통 파일이 아니거나 없으면 null. */
fun interface FileFactsReader {
    fun read(file: Path): FileFacts?
}

object RealFileFacts : FileFactsReader {
    private val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")

    // 윈도우의 파일 속성: 내용이 이 PC에 없어서 읽으려면 가져와야 하는 파일.
    private const val OFFLINE = 0x1000
    private const val RECALL_ON_OPEN = 0x40000
    private const val RECALL_ON_DATA_ACCESS = 0x400000

    override fun read(file: Path): FileFacts? = try {
        val a = Files.readAttributes(file, BasicFileAttributes::class.java)
        if (!a.isRegularFile) null else FileFacts(a.creationTime().toMillis(), a.size(), a.lastModifiedTime().toMillis(), onlineOnly(file))
    } catch (e: IOException) {
        null
    }

    private fun onlineOnly(file: Path): Boolean {
        if (!windows) return false
        return try {
            val bits = Files.getAttribute(file, "dos:attributes") as? Int ?: return false
            bits and (OFFLINE or RECALL_ON_OPEN or RECALL_ON_DATA_ACCESS) != 0
        } catch (e: Exception) {
            false
        }
    }
}
