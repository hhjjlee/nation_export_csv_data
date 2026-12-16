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

    /** 자막 입힌 동영상 이름: "movie.mp4" → "SUB_movie.mp4"(앞에 SUB_를 붙여 자막 입힌 영상인 걸 바로 알게). */
    fun video(videoName: String): String = "SUB_${base(videoName)}.mp4"

    /** 1.0.19 이전의 자막 입힌 동영상 이름: "movie.mp4" → "movie.sub.mp4"(예전에 만든 것을 찾을 때). */
    fun legacyVideo(videoName: String): String = "${base(videoName)}.sub.mp4"

    private fun base(name: String): String {
        val noExt = if ('.' in name) name.substringBeforeLast('.') else name
        return noExt.replace(forbidden, "_").trim().ifEmpty { "subtitle" }
    }
}
