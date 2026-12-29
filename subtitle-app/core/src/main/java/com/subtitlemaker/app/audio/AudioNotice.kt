package com.subtitlemaker.app.audio

/**
 * 편집 화면에 띄울 소리 추출 안내. [warning]: 소리가 영상보다 많이 짧다는 경고(없으면 null). [details]: 이유를 짐작할 수 있는
 * 추출 기록(건너뛴 구간, 무음으로 채운 빈 구간, 따라간 스트림 등).
 */
class AudioNotice(val warning: String?, val details: List<String>, val incompleteFile: Boolean = false) {
    companion object {
        /** 끝까지 꺼냈어도 알려 줄 만한 기록: 그 부분엔 자막이 없거나 시각이 조정됐다. */
        private val NOTEWORTHY = listOf("건너뛰", "무음", "따라갔", "패킷이 없", "풀지 못한", "이어 붙여", "설정(")

        /**
         * [audioMs]: 꺼낸 소리 길이. [playerMs]: 플레이어가 읽은 영상 길이(모르면 0). 플레이어가 모르면(목차 없는 TS 등)
         * 소리 추출 때 잰 길이([report]의 videoMs)로 판단한다. 알릴 게 없으면 null.
         */
        fun of(audioMs: Long, playerMs: Long, report: AudioReport?): AudioNotice? {
            val videoMs = if (playerMs > 0) playerMs else report?.videoMs ?: 0
            val short = AudioLengthCheck.warningFor(audioMs, videoMs)
            val notes = report?.notes.orEmpty()
            // 파일이 덜 받아졌으면 다시 만들어도 같으므로, 다시 시도하라고 하지 않고 원본을 다시 받으라고 한다.
            val incomplete = short != null && report?.copy(audioMs = audioMs, videoMs = videoMs)?.incompleteFile == true
            val warning = if (incomplete) AudioLengthCheck.incompleteFileWarning(audioMs, videoMs, report.presentPercent) else short
            val details = if (warning != null) notes else notes.filter { n -> NOTEWORTHY.any { n.contains(it) } }
            if (warning == null && details.isEmpty()) return null
            return AudioNotice(warning, details, incomplete)
        }
    }
}
