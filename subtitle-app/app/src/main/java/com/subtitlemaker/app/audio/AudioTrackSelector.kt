package com.subtitlemaker.app.audio

object AudioTrackSelector {
    /** 첫 번째 오디오 트랙의 인덱스. 오디오가 없으면 null. */
    fun select(mimes: List<String?>): Int? = mimes.indexOfFirst { it?.startsWith("audio/") == true }.takeIf { it >= 0 }
}

class NoAudioTrackException : Exception("이 동영상에는 오디오 트랙이 없습니다.")
