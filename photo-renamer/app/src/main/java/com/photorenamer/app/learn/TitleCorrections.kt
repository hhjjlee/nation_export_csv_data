package com.photorenamer.app.learn

import com.photorenamer.app.naming.DateStyle
import com.photorenamer.app.naming.FileNames
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.rename.ProposalItem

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
     * 사용자가 그 자리의 날짜를 다른 날짜로 고쳐 적었어도 날짜로 보고 뺀다.
     */
    fun userTitle(userBase: String, dateText: String, rules: NameRules): String {
        var s = FileNames.cleanBase(userBase)
        if (rules.pattern != NamePattern.TITLE_ONLY) {
            val date = dateShape(rules.dateStyle)
            val slot = if (rules.pattern == NamePattern.TITLE_DATE) Regex("_$date$") else Regex("^${date}_")
            s = if (slot.containsMatchIn(s)) slot.replace(s, "") else if (dateText.isNotEmpty()) s.replace(dateText, "") else s
        }
        return s.trim(*SEPARATORS)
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
