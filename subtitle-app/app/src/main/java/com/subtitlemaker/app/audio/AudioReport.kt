package com.subtitlemaker.app.audio

/**
 * 소리를 어떻게 꺼냈는지 남기는 진단 기록. 편집 화면·작업 목록에서 "소리가 일부만 나왔다"를 알리고 이유를 보여 준다.
 * [videoMs]는 기대한 길이(트랙·플레이어·재생 시각 기준, 아무도 모르면 파일 크기로 잡은 최소 길이). 모르면 null.
 */
data class AudioReport(val method: String, val audioMs: Long, val videoMs: Long?, val notes: List<String>) {
    /** 편집 화면 경고와 같은 기준: 영상 길이의 90% 미만이고 3초 넘게 모자라다. */
    val short: Boolean get() = videoMs != null && AudioLengthCheck.warningFor(audioMs, videoMs) != null

    /** 한 줄에 "이름<탭>값" 하나씩. 메모는 줄마다 하나. */
    fun encode(): String = buildString {
        line("method", method)
        line("audioMs", audioMs.toString())
        videoMs?.let { line("videoMs", it.toString()) }
        notes.forEach { line("note", it) }
    }

    private fun StringBuilder.line(key: String, value: String) {
        append(key).append('\t').append(value.replace('\n', ' ').replace('\t', ' ').replace('\r', ' ')).append('\n')
    }

    companion object {
        fun decode(text: String): AudioReport? {
            var method: String? = null
            var audioMs: Long? = null
            var videoMs: Long? = null
            val notes = mutableListOf<String>()
            for (line in text.lineSequence()) {
                val tab = line.indexOf('\t')
                if (tab < 0) continue
                val value = line.substring(tab + 1)
                when (line.substring(0, tab)) {
                    "method" -> method = value
                    "audioMs" -> audioMs = value.toLongOrNull()
                    "videoMs" -> videoMs = value.toLongOrNull()
                    "note" -> notes += value
                }
            }
            return AudioReport(method ?: return null, audioMs ?: return null, videoMs, notes)
        }
    }
}
