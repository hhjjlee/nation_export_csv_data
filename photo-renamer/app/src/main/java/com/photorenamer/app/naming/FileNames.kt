package com.photorenamer.app.naming

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 파일 이름을 다루는 순수 규칙. AI는 제목만 짓고, 나머지는 모두 여기서 한다. */
object FileNames {
    /** AI가 지은 제목의 최대 글자 수. */
    const val TITLE_MAX = 40

    /** 사용자가 직접 고친 이름(확장자 제외)의 최대 글자 수. */
    const val BASE_MAX = 120

    /** 확장자를 포함한 이름의 최대 바이트 수(UTF-8). 파일 시스템 한도 255에서 중복 번호 몫을 남긴다. */
    const val MAX_BYTES = 240

    private const val ZERO_WIDTH_JOINER = 0x200D
    private val ILLEGAL = "\\/:*?\"<>|".map { it.code }.toSet()
    private val SPACES = Regex(" {2,}")
    private val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")

    fun cleanTitle(raw: String): String = clean(raw, TITLE_MAX)

    fun cleanBase(raw: String): String = clean(raw, BASE_MAX)

    /** 쓸 수 없는 문자를 지우고 공백을 정리한 뒤 [maxCodePoints] 글자로 자른다. 남는 것이 없으면 빈 문자열. */
    private fun clean(raw: String, maxCodePoints: Int): String {
        val sb = StringBuilder(raw.length)
        raw.codePoints().forEach { cp ->
            when {
                Character.isWhitespace(cp) || Character.isSpaceChar(cp) -> sb.append(' ')
                cp in ILLEGAL || Character.isISOControl(cp) -> {}
                // 방향 바꾸기 같은 보이지 않는 서식 문자는 지운다(이모지를 잇는 문자만 남긴다).
                Character.getType(cp) == Character.FORMAT.toInt() && cp != ZERO_WIDTH_JOINER -> {}
                else -> sb.appendCodePoint(cp)
            }
        }
        var s = trimEdges(SPACES.replace(sb, " "))
        if (s.codePointCount(0, s.length) > maxCodePoints) {
            s = trimEdges(s.substring(0, s.offsetByCodePoints(0, maxCodePoints)))
        }
        return s
    }

    private fun trimEdges(s: String) = s.trim { it == ' ' || it == '.' }

    /** 이름을 (확장자 뺀 부분, 점을 포함한 확장자)로 나눈다. 확장자가 없으면 두 번째가 빈 문자열. */
    fun split(name: String): Pair<String, String> {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return name to ""
        val ext = name.substring(dot + 1)
        val looksLikeExtension = ext.length <= 5 &&
            ext.all { it.code < 128 && it.isLetterOrDigit() } &&
            ext.any { it.isLetter() }
        return if (looksLikeExtension) name.substring(0, dot) to name.substring(dot) else name to ""
    }

    /** 이름에 들어가는 날짜 글자. */
    fun dateText(date: LocalDate, style: DateStyle): String = date.format(DateTimeFormatter.ofPattern(style.pattern, Locale.ROOT))

    /** 제목과 날짜를 [pattern] 모양으로 잇는다(확장자 제외). */
    fun compose(title: String, date: LocalDate, pattern: NamePattern, style: DateStyle): String {
        val d = dateText(date, style)
        return when (pattern) {
            NamePattern.TITLE_DATE -> "${title}_$d"
            NamePattern.DATE_TITLE -> "${d}_$title"
            NamePattern.TITLE_ONLY -> title
        }
    }

    /** [base]+[ext]가 [maxBytes]를 넘지 않도록 [base]의 뒤를 글자 단위로 자른다. */
    fun fit(base: String, ext: String, maxBytes: Int = MAX_BYTES): String {
        var b = base
        while (b.isNotEmpty() && (b + ext).toByteArray(Charsets.UTF_8).size > maxBytes) {
            b = b.substring(0, b.offsetByCodePoints(b.length, -1))
        }
        return if (b.length == base.length) base else trimEdges(b)
    }

    /** 사진 파일 자체의 날짜: 촬영 시각 → 수정 시각 → 추가된 시각 순으로 처음 있는 것. */
    fun fileDate(takenMs: Long?, modifiedSec: Long, addedSec: Long, zone: ZoneId): LocalDate {
        val ms = when {
            takenMs != null && takenMs > 0 -> takenMs
            modifiedSec > 0 -> modifiedSec * 1000
            else -> addedSec * 1000
        }
        return Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    }

    /** 설정에 따라 이름에 넣을 날짜를 고른다. [contentDate]는 AI가 사진에서 읽은 날짜(YYYY-MM-DD)다. */
    fun pickDate(source: DateSource, contentDate: String?, fileDate: LocalDate, today: LocalDate): LocalDate {
        if (source == DateSource.CONTENT_FIRST) parseContentDate(contentDate, today)?.let { return it }
        return fileDate
    }

    /** 형식이 맞고 실제로 있는 날짜이며 터무니없지 않을 때만 받아들인다(AI가 잘못 읽은 값을 거른다). */
    fun parseContentDate(text: String?, today: LocalDate): LocalDate? {
        val t = text?.trim().orEmpty()
        if (!ISO_DATE.matches(t)) return null
        val d = runCatching { LocalDate.parse(t) }.getOrNull() ?: return null
        return d.takeIf { it.year >= 1990 && !it.isAfter(today.plusYears(5)) }
    }
}
