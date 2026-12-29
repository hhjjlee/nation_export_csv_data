package com.subtitlemaker.desktop

import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class DroppedFilesTest {
    private class Fake(private val flavor: DataFlavor?, private val data: Any?) : Transferable {
        override fun getTransferDataFlavors() = flavor?.let { arrayOf(it) } ?: emptyArray()
        override fun isDataFlavorSupported(f: DataFlavor) = f == flavor
        override fun getTransferData(f: DataFlavor): Any? = if (f == flavor) data else throw UnsupportedOperationException()
    }

    @Test
    fun fileList_returnsTheFiles() {
        val files = listOf(File("/a.mp4"), File("/b.mkv"))
        assertEquals(files, droppedFiles(Fake(DataFlavor.javaFileListFlavor, files)))
    }

    @Test
    fun nonFileDrag_returnsEmpty_insteadOfThrowing() {
        // 글자나 그림을 끌어다 놓으면(파일 목록이 아니면) 예외 없이 빈 목록이어야 한다.
        assertEquals(emptyList<File>(), droppedFiles(Fake(DataFlavor.stringFlavor, "그냥 글자")))
    }

    @Test
    fun unsupportedData_returnsEmpty() {
        assertEquals(emptyList<File>(), droppedFiles(Fake(null, null)))
    }
}
