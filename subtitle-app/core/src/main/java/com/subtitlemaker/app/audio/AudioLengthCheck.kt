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

    /** 동영상 파일이 덜 받아져 소리가 짧을 때: 다시 만들어도 같으니 원본을 다시 받으라고 한다. [percent]: 내용이 있는 앞부분(%). */
    fun incompleteFileWarning(audioMs: Long, videoMs: Long, percent: Int?): String =
        "오디오 ${sec(audioMs)} / 영상 ${sec(videoMs)} — 동영상 파일이 덜 받아졌어요. " +
            (if (percent != null) "파일의 앞 $percent%까지만 내용이 있고 그 뒤는 비어 있어서(0으로 채워짐), " else "파일의 뒷부분이 없어서, ") +
            "다시 만들어도 결과가 같아요(다른 플레이어에서도 앞부분만 재생돼요). " +
            "원본을 끝까지 다시 내려받은 뒤 새로 등록해 주세요."

    private fun sec(ms: Long) = String.format(Locale.ROOT, "%.0f초", ms / 1000.0)
}
