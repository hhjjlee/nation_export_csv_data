package com.subtitlemaker.app.sync

import java.io.File
import java.io.IOException

/**
 * 작업별 싱크 자료: 소리 크기의 흐름(.env, 자동 맞추기에 쓴다)과 맞추기 전 시간(.times, 되돌리기에 쓴다).
 * 동영상 사본이나 소리(PCM)와 달리 작아서, "사본 정리" 뒤에도 남겨 둔다.
 */
class SyncFiles(private val dir: File) {
    private fun envelopeFile(jobId: Long) = File(dir, "$jobId.env")
    private fun backupFile(jobId: Long) = File(dir, "$jobId.times")

    fun envelope(jobId: Long): SpeechEnvelope? = read(envelopeFile(jobId))?.takeIf { it.isNotEmpty() }?.let(SpeechEnvelope::fromBytes)

    fun saveEnvelope(jobId: Long, envelope: SpeechEnvelope) = write(envelopeFile(jobId), envelope.toBytes())

    fun hasBackup(jobId: Long): Boolean = backupFile(jobId).isFile

    fun backup(jobId: Long): List<SyncBackup.TimeStamp>? = read(backupFile(jobId))?.let { SyncBackup.decode(String(it, Charsets.UTF_8)) }

    fun saveBackup(jobId: Long, backup: List<SyncBackup.TimeStamp>) = write(backupFile(jobId), SyncBackup.encode(backup).toByteArray(Charsets.UTF_8))

    fun deleteBackup(jobId: Long) {
        backupFile(jobId).delete()
    }

    fun delete(jobId: Long) {
        envelopeFile(jobId).delete()
        backupFile(jobId).delete()
    }

    private fun read(file: File): ByteArray? = try {
        if (file.isFile) file.readBytes() else null
    } catch (_: IOException) {
        null
    }

    /**
     * 쓰다가 끊겨도 반쯤 쓴 파일이 남지 않게, 옆에 다 쓴 뒤 이름을 바꾼다.
     * 옆 파일의 이름은 쓸 때마다 다르다: 같은 작업의 자료를 두 곳에서 함께 저장해도(자막이 막 완성될 때와
     * 편집기의 자동 맞추기) 서로의 파일에 섞어 쓰지 않고, 둘 중 하나가 온전히 남는다.
     */
    private fun write(file: File, bytes: ByteArray) {
        dir.mkdirs()
        val tmp = File.createTempFile(file.name + ".", ".tmp", dir)
        try {
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) throw IOException("싱크 자료를 저장하지 못했어요.")
        } catch (e: IOException) {
            tmp.delete()
            throw e
        }
    }
}
