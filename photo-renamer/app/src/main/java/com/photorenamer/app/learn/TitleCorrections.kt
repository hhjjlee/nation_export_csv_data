package com.photorenamer.app.learn

import com.photorenamer.app.naming.DateStyle
import com.photorenamer.app.naming.FileNames
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.rename.ProposalItem
import java.time.LocalDate

/** AI가 지은 제목과, 사용자가 그것을 고쳐서 실제로 쓴 제목. */
data class TitleCorrection(val aiTitle: String, val userTitle: String)

/**
 * 미리보기에서 사용자가 AI의 이름을 고친 것을 가려낸다.
 * 앱이 붙인 날짜는 비교에서 뺀다. 날짜의 위치와 형식은 설정("이름 모양")이 정하는 것이지 AI가 배울 규칙이 아니다.
 */
object TitleCorrections {
    /** 한 번에 AI에게 보내는 고친 제목의 최대 개수. */
    const val MAX = 30

    private val SEPARATORS = charArrayOf(' ', '_', '-')

    /**
     * 사용자가 적은 이름([userBase], 확장자 제외)에서 앱이 붙인 날짜([dateText])를 빼고 제목만 남긴다.
     *
     * - 날짜 자리(이름 모양에 따라 맨 뒤 또는 맨 앞)에 날짜가 있으면 뺀다. 사용자가 그 날짜를 다른 날짜로 고쳐 적었거나
     *   구분 기호를 바꿔 적었어도 날짜로 본다. 다만 달력에 없는 숫자(금액, 주문 번호 등)는 날짜가 아니라 제목의 일부다.
     * - 날짜 자리에 없으면, 앱이 붙인 날짜가 다른 숫자와 붙지 않고 홀로 적힌 곳을 찾아 뺀다.
     */
    fun userTitle(userBase: String, dateText: String, rules: NameRules): String {
        val s = FileNames.cleanBase(userBase)
        if (rules.pattern == NamePattern.TITLE_ONLY) return s.trim(*SEPARATORS)
        val shape = dateShape(rules.dateStyle)
        val slot = if (rules.pattern == NamePattern.TITLE_DATE) Regex("(?:^|[ _-])($shape)$") else Regex("^($shape)(?:[ _-]|$)")
        val inSlot = slot.find(s)?.takeIf { it.groupValues[1] == dateText || isRealDate(it.groupValues[1], rules.dateStyle) }
        val rest = when {
            inSlot != null -> s.removeRange(inSlot.range)
            dateText.isNotEmpty() -> withoutStandalone(s, dateText)
            else -> s
        }
        return rest.trim(*SEPARATORS)
    }

    /** [s]에서 [date]가 앞뒤로 숫자와 붙지 않고 홀로 적힌 곳을 모두 뺀다. 뺀 자리의 구분 기호는 하나만 남긴다. */
    private fun withoutStandalone(s: String, date: String): String {
        val alone = Regex("(?<![0-9])${Regex.escape(date)}(?![0-9])")
        var rest = s
        while (true) {
            val m = alone.find(rest) ?: return rest
            val left = rest.substring(0, m.range.first)
            val right = rest.substring(m.range.last + 1)
            rest = if (left.isNotEmpty() && left.last() in SEPARATORS) left + right.trimStart(*SEPARATORS) else left + right
        }
    }

    /** [text]가 [style] 형식으로 읽었을 때 달력에 실제로 있는 날짜인지. */
    private fun isRealDate(text: String, style: DateStyle): Boolean {
        val digits = text.filter { it.isDigit() }
        val (year, month, day) = when (style) {
            DateStyle.DASHED, DateStyle.COMPACT -> Triple(digits.take(4), digits.substring(4, 6), digits.substring(6, 8))
            DateStyle.SHORT -> Triple("20" + digits.take(2), digits.substring(2, 4), digits.substring(4, 6))
        }
        return runCatching { LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.isSuccess
    }

    /**
     * [items] 가운데 AI가 제목을 지었고, 사용자가 고쳤고, 실제로 이름이 바뀌었거나 사본으로 저장된([doneUris]) 것만 모은다.
     * 날짜를 뺀 제목이 AI의 제목과 같으면(공백·대소문자 차이 포함) 고친 것이 아니다.
     */
    fun collect(items: List<ProposalItem>, doneUris: Set<String>, rules: NameRules): List<TitleCorrection> =
        items.asSequence()
            .filter { it.edited && it.photo.uri in doneUris }
            .mapNotNull { item ->
                val ai = item.aiTitle?.trim().orEmpty()
                val user = userTitle(item.base, item.dateText, rules)
                if (ai.isEmpty() || user.isEmpty() || user.equals(ai, ignoreCase = true)) null else TitleCorrection(ai, user)
            }
            .distinct()
            .take(MAX)
            .toList()

    private fun dateShape(style: DateStyle): String = when (style) {
        DateStyle.DASHED -> """\d{4}-\d{2}-\d{2}"""
        DateStyle.COMPACT -> """\d{8}"""
        DateStyle.SHORT -> """\d{6}"""
    }
}
