package com.subtitlemaker.app.rules

import com.subtitlemaker.app.model.Segment

/** 찾아 바꾸기 규칙을 번역된 자막(한국어)에만 적용한다. 원문은 그대로 둔다. */
object ReplaceRules {
    data class Result(val segments: List<Segment>, val changedLines: Int)

    private val spaces = Regex("""[ \t]{2,}""")

    fun apply(segments: List<Segment>, rulesText: String): Result {
        val rules = RuleLines.parse(rulesText, allowEmptyTarget = true)
        if (rules.isEmpty()) return Result(segments, 0)
        var changed = 0
        val out = segments.map { s ->
            val ko = s.korean ?: return@map s
            val next = apply(ko, rules)
            if (next == ko || next.isBlank()) s else s.copy(korean = next).also { changed++ }
        }
        return Result(out, changed)
    }

    private fun apply(text: String, rules: List<RulePair>): String {
        var t = text
        for (r in rules) t = t.replace(r.from, r.to)
        if (rules.any { it.to.isEmpty() }) {
            t = t.lines().joinToString("\n") { it.replace(spaces, " ").trim() }
        }
        return t
    }
}
