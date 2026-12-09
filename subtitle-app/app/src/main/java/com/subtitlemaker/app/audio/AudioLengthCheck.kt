package com.subtitlemaker.app.audio

import java.util.Locale

/**
 * 완성된 작업에서 꺼낸 소리가 영상보다 눈에 띄게 짧은지 보여 줄 경고 문구.
 * [AudioAttempts]가 "끝까지 꺼냈다"로 보는 기준과 같다: 영상 길이의 90% 미만이고 3초 넘게 모자라면 짧다고 본다.
 */
object AudioLengthCheck {
    fun warningFor(audioMs: Long, videoMs: Long): String? {
        if (videoMs <= 0 || audioMs * 10 >= videoMs * 9 || videoMs - audioMs <= 3000) return null
        return "오디오 ${sec(audioMs)} / 영상 ${sec(videoMs)} — 오디오가 영상보다 많이 짧아요. " +
            "오디오 트랙 자체가 짧은 동영상이거나, 소리 추출이 잘렸을 수 있어요. " +
            "아래 \"자막 처음부터 다시 만들기\"로 다시 시도해 보세요."
    }

    private fun sec(ms: Long) = String.format(Locale.ROOT, "%.0f초", ms / 1000.0)
}
