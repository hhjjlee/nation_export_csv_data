package com.subtitlemaker.app.audio

import java.io.File

/**
 * 작업별 소리(PCM) 캐시. 지금 추출기로 끝까지 꺼낸 PCM에만 검증 표시(.ok)를 남긴다.
 * 예전 버전이 남긴 PCM은 앞부분만 잘린 소리일 수 있어 표시가 없으면 다시 꺼낸다.
 */
object PcmCache {
    private fun mark(pcm: File) = File(pcm.path + ".ok")

    fun isValid(pcm: File): Boolean = AudioAttempts.isUsable(pcm) && mark(pcm).isFile

    fun markComplete(pcm: File) = mark(pcm).writeText("1")

    /** PCM과 검증 표시, 추출 중 임시 파일까지 지운다. */
    fun clear(pcm: File) {
        listOf(pcm, mark(pcm), File(pcm.path + ".part"), File(pcm.path + ".best")).forEach { it.delete() }
    }
}
