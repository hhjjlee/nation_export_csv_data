package com.subtitlemaker.app.export

import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.rules.FileNameRule
import java.time.LocalDate

object SrtFileName {
    private val forbidden = Regex("""[\\/:*?"<>|]""")

    /** "movie.mp4" + KOREAN → "movie.ko.srt". 파일명에 못 쓰는 글자는 _로 바꾼다. */
    fun of(videoName: String, mode: SubtitleMode, rule: FileNameRule = DEFAULT, today: LocalDate = LocalDate.now()): String {
        val suffix = when (mode) {
            SubtitleMode.KOREAN -> "ko"
            SubtitleMode.DUAL -> "dual"
            SubtitleMode.SOURCE -> "orig"
        }
        val r = rule.clean()
        return "${r.srt}${r.stamp(base(videoName), today)}.$suffix.srt"
    }

    /** 자막 입힌 동영상 이름: "movie.mp4" → "SUB_movie.mp4"(앞에 SUB_를 붙여 자막 입힌 영상인 걸 바로 알게). */
    fun video(videoName: String, rule: FileNameRule = DEFAULT, today: LocalDate = LocalDate.now()): String =
        rule.clean().let { "${it.sub}${it.stamp(base(videoName), today)}.mp4" }

    /** 1.0.19 이전의 자막 입힌 동영상 이름: "movie.mp4" → "movie.sub.mp4"(예전에 만든 것을 찾을 때). */
    fun legacyVideo(videoName: String): String = "${base(videoName)}.sub.mp4"

    /** 캡처한 장면: "movie.mp4" + 54.32초 → "CAP_movie_0-00-54.320.png". */
    fun capture(videoName: String, positionMs: Long, rule: FileNameRule = DEFAULT, today: LocalDate = LocalDate.now()): String =
        rule.clean().let { "${it.capture}${it.stamp(base(videoName), today)}_${clock(positionMs)}.png" }

    /** GIF: "movie.mp4" + 시작 54.32초 → "GIF_movie_0-00-54.320.gif". */
    fun gif(videoName: String, startMs: Long, rule: FileNameRule = DEFAULT, today: LocalDate = LocalDate.now()): String =
        rule.clean().let { "${it.gif}${it.stamp(base(videoName), today)}_${clock(startMs)}.gif" }

    /** 편집한 동영상: "movie.avi" → "EDIT_movie.mp4". */
    fun edited(videoName: String, rule: FileNameRule = DEFAULT, today: LocalDate = LocalDate.now()): String =
        rule.clean().let { "${it.edit}${it.stamp(base(videoName), today)}.mp4" }

    /** 동영상 편집기로 만든 것: "movie.avi" → "CUT_movie.mp4", 조각마다 따로면 [part]를 붙여 "CUT_movie_02.mp4". */
    fun cut(videoName: String, part: Int? = null, rule: FileNameRule = DEFAULT, today: LocalDate = LocalDate.now()): String =
        rule.clean().let { r -> r.cut + r.stamp(base(videoName), today) + (part?.let { "_%02d".format(it) } ?: "") + ".mp4" }

    /** 직접 정한 이름: "여행" → "여행.mp4", 조각마다 따로면 "여행_02.mp4". 확장자는 떼고 다시 붙인다. 비면 null. */
    fun custom(name: String, part: Int?): String? {
        if (name.isBlank()) return null
        val b = base(name.trim())
        return b + (part?.let { "_%02d".format(it) } ?: "") + ".mp4"
    }

    /** 파일 이름에 쓸 수 있는 시각: 시-분-초.밀리초(:는 못 쓴다). */
    private val DEFAULT = FileNameRule()

    private fun clock(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        return "%d-%02d-%02d.%03d".format(t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, t % 1000)
    }

    private fun base(name: String): String {
        val noExt = if ('.' in name) name.substringBeforeLast('.') else name
        return noExt.replace(forbidden, "_").trim().ifEmpty { "subtitle" }
    }
}
