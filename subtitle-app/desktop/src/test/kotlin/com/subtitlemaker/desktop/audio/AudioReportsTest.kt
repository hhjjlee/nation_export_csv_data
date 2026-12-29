package com.subtitlemaker.desktop.audio

import com.subtitlemaker.app.audio.AudioReport
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioReportsTest {
    private val dir: File = Files.createTempDirectory("reports").toFile()
    private val reports = AudioReports { id -> File(dir, "$id.audio.txt") }

    @Test
    fun savesAndLoadsBack() {
        reports.save(7, AudioReport("ffmpeg", audioMs = 2000, videoMs = 10000, notes = listOf("영상 길이: 10초")))
        val back = reports.load(7)!!
        assertEquals("ffmpeg", back.method)
        assertEquals(2000L, back.audioMs)
        assertEquals(10000L, back.videoMs)
        assertTrue(back.short)
    }

    @Test
    fun missing_isNull_delete_removes() {
        assertNull(reports.load(99))
        reports.save(3, AudioReport("ffmpeg", 1000, 1000, emptyList()))
        reports.delete(3)
        assertNull(reports.load(3))
    }
}
