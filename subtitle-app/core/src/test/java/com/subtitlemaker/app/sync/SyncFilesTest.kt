package com.subtitlemaker.app.sync

import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SyncFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val files by lazy { SyncFiles(File(tmp.root, "sync")) }
    private val backup = listOf(SyncBackup.TimeStamp(0, 1000, 2000), SyncBackup.TimeStamp(1, 3000, 4500))

    @Test fun nothingSaved_readsAsNothing() {
        assertNull(files.envelope(7))
        assertNull(files.backup(7))
        assertFalse(files.hasBackup(7))
    }

    @Test fun envelope_roundTrip() {
        val env = SpeechEnvelope.fromBytes(byteArrayOf(0, 40, 120, -1))
        files.saveEnvelope(7, env)
        assertArrayEquals(env.toBytes(), files.envelope(7)!!.toBytes())
        assertNull(files.envelope(8))
    }

    @Test fun backup_roundTrip() {
        files.saveBackup(7, backup)
        assertTrue(files.hasBackup(7))
        assertEquals(backup, files.backup(7))
    }

    @Test fun deleteBackup_keepsTheEnvelope() {
        files.saveEnvelope(7, SpeechEnvelope.fromBytes(byteArrayOf(1, 2)))
        files.saveBackup(7, backup)
        files.deleteBackup(7)
        assertFalse(files.hasBackup(7))
        assertEquals(2, files.envelope(7)!!.frameCount)
    }

    @Test fun delete_removesEverythingOfThatJobOnly() {
        files.saveEnvelope(7, SpeechEnvelope.fromBytes(byteArrayOf(1, 2)))
        files.saveBackup(7, backup)
        files.saveBackup(70, backup)
        files.delete(7)
        assertNull(files.envelope(7))
        assertNull(files.backup(7))
        assertEquals(backup, files.backup(70))
    }

    @Test fun saving_leavesNoTemporaryFiles() {
        files.saveEnvelope(7, SpeechEnvelope.fromBytes(byteArrayOf(1, 2)))
        files.saveBackup(7, backup)
        assertEquals(listOf("7.env", "7.times"), File(tmp.root, "sync").list()!!.sorted())
    }

    /** 자막이 막 완성될 때(소리 파일을 지우며 남김)와 편집기의 자동 맞추기가 같은 작업의 흐름을 함께 저장할 수 있다. */
    @Test fun twoSavesAtOnce_bothSucceedAndLeaveOneWholeEnvelope() {
        val a = SpeechEnvelope.fromBytes(ByteArray(200_000) { 10 })
        val b = SpeechEnvelope.fromBytes(ByteArray(300_000) { 20 })
        val barrier = CyclicBarrier(2)
        val errors = ConcurrentLinkedQueue<Throwable>()
        listOf(a, b).map { env ->
            thread {
                repeat(100) {
                    barrier.await()
                    try {
                        files.saveEnvelope(7, env)
                    } catch (e: Throwable) {
                        errors += e
                    }
                }
            }
        }.forEach { it.join() }

        assertEquals(emptyList<Throwable>(), errors.toList())
        val saved = files.envelope(7)!!.toBytes()
        assertTrue(saved.contentEquals(a.toBytes()) || saved.contentEquals(b.toBytes()))
        assertEquals(listOf("7.env"), File(tmp.root, "sync").list()!!.sorted())
    }
}
