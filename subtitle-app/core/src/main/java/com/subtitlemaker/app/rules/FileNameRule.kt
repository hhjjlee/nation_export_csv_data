package com.subtitlemaker.app.rules

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 만드는 파일 이름의 앞 글자(종류마다)와 날짜 붙이기. 기본값은 예전과 같은 이름. */
data class FileNameRule(
    val srt: String = "",
    val sub: String = "SUB_",
    val capture: String = "CAP_",
    val gif: String = "GIF_",
    val edit: String = "EDIT_",
    val cut: String = "CUT_",
    /** 이름 바로 뒤에 날짜(20261217)를 붙인다. */
    val addDate: Boolean = false,
) {
    /** 파일 이름에 못 쓰는 글자를 _로, 앞뒤 공백을 빼고, 길이를 [MAX_PREFIX]로. */
    fun clean(): FileNameRule = copy(srt = fix(srt), sub = fix(sub), capture = fix(capture), gif = fix(gif), edit = fix(edit), cut = fix(cut))

    /** "movie" → "movie_20261217"(날짜를 붙일 때). */
    fun stamp(base: String, today: LocalDate): String = if (addDate) "${base}_${today.format(DATE)}" else base

    /** 설정 화면에 보여 줄 자막 입힌 동영상 이름 예. */
    fun example(today: LocalDate = LocalDate.now()): String = "${clean().sub}${stamp("동영상", today)}.mp4"

    companion object {
        const val MAX_PREFIX = 20
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
        private val forbidden = Regex("""[\\/:*?"<>|\r\n\t]""")
        private fun fix(p: String) = p.replace(forbidden, "_").trim().take(MAX_PREFIX)
    }
}
