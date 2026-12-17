package com.subtitlemaker.desktop.ui

import com.subtitlemaker.desktop.AppContainer
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser

/** Windows 기본 파일 열기 창으로 동영상을 여러 개 고른다. 취소하면 빈 목록. */
fun pickVideos(owner: Frame?): List<File> {
    val dialog = FileDialog(owner, "동영상 고르기", FileDialog.LOAD).apply {
        isMultipleMode = true
        // Windows는 이름 칸의 와일드카드로 거르고, 다른 OS는 필터로 거른다.
        file = AppContainer.VIDEO_EXTENSIONS.joinToString(";") { "*.$it" }
        setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in AppContainer.VIDEO_EXTENSIONS }
        isVisible = true
    }
    return dialog.files.orEmpty().toList()
}

/** 폴더 하나를 고른다. 취소하면 null. */
fun pickFolder(start: String?): File? {
    val chooser = JFileChooser(start?.let(::File)).apply {
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        dialogTitle = "저장할 폴더 고르기"
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

/** 파일이 들어 있는 폴더를 탐색기로 연다. */
fun openFolderOf(file: File) {
    val dir = if (file.isDirectory) file else file.parentFile ?: return
    try {
        Desktop.getDesktop().open(dir)
    } catch (_: Exception) {
    }
}

/** 파일을 기본 프로그램으로 연다(동영상이면 기본 플레이어). */
fun openFile(file: File) {
    try {
        Desktop.getDesktop().open(file)
    } catch (_: Exception) {
    }
}
