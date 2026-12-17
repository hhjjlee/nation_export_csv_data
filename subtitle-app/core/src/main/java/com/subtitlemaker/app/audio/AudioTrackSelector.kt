package com.subtitlemaker.app.audio

object AudioTrackSelector {
    /** 첫 번째 오디오 트랙의 인덱스. 오디오가 없으면 null. */
    fun select(mimes: List<String?>): Int? = mimes.indexOfFirst { it?.startsWith("audio/") == true }.takeIf { it >= 0 }

    /** 모든 오디오 트랙의 인덱스(파일 순서). 첫 트랙이 비어 있거나 못 읽는 파일이 있어 차례로 시도한다. */
    fun candidates(mimes: List<String?>): List<Int> = mimes.indices.filter { mimes[it]?.startsWith("audio/") == true }
}

class NoAudioTrackException(detail: String = "이 동영상에는 오디오 트랙이 없습니다.") : Exception(detail)
