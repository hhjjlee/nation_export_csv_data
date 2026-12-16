package com.subtitlemaker.desktop

import com.subtitlemaker.app.sync.SyncFiles
import java.io.File

/** 프로그램이 쓰는 폴더들. Windows는 `%APPDATA%\SubtitleMaker`, 그 밖은 `~/.subtitlemaker`. */
class AppDirs(val root: File) {
    val jobs = File(root, "jobs")
    val pcm = File(root, "pcm")
    val sync = File(root, "sync")
    val work = File(root, "work")
    val reports = File(root, "reports")
    val settingsFile = File(root, "settings.json")
    val burnQueueFile = File(root, "burn-queue.txt")
    val syncFiles = SyncFiles(sync)

    fun pcmFile(jobId: Long) = File(pcm, "$jobId.pcm")

    fun reportFile(jobId: Long) = File(reports, "$jobId.audio.txt")

    companion object {
        fun default(): AppDirs {
            val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
            return AppDirs(if (appData != null) File(appData, "SubtitleMaker") else File(System.getProperty("user.home"), ".subtitlemaker"))
        }
    }
}
