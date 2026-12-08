package com.subtitlemaker.app.export

import com.subtitlemaker.app.model.SubtitleMode

object SrtFileName {
    private val forbidden = Regex("""[\\/:*?"<>|]""")

    /** "movie.mp4" + KOREAN → "movie.ko.srt". 파일명에 못 쓰는 글자는 _로 바꾼다. */
    fun of(videoName: String, mode: SubtitleMode): String {
        val suffix = when (mode) {
            SubtitleMode.KOREAN -> "ko"
            SubtitleMode.DUAL -> "dual"
            SubtitleMode.SOURCE -> "orig"
        }
        return "${base(videoName)}.$suffix.srt"
    }

    /** 자막 입힌 동영상 이름: "movie.mp4" → "movie.sub.mp4". */
    fun video(videoName: String): String = "${base(videoName)}.sub.mp4"

    private fun base(name: String): String {
        val noExt = if ('.' in name) name.substringBeforeLast('.') else name
        return noExt.replace(forbidden, "_").trim().ifEmpty { "subtitle" }
    }
}
