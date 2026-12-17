package com.subtitlemaker.app.rules

data class RulePair(val from: String, val to: String)

/** 한 줄에 하나씩 적은 "원래 말 = 바꿀 말"(→, ->, =>, = 모두 됨). 빈 줄·#으로 시작하는 줄은 건너뛴다. */
object RuleLines {
    private val separator = Regex("""\s*(→|->|=>|=)\s*""")

    fun parse(text: String, allowEmptyTarget: Boolean = false): List<RulePair> = text.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .mapNotNull { line ->
            val m = separator.find(line) ?: return@mapNotNull null
            val from = line.substring(0, m.range.first).trim()
            val to = line.substring(m.range.last + 1).trim()
            if (from.isEmpty() || (to.isEmpty() && !allowEmptyTarget)) null else RulePair(from, to)
        }
        .toList()
}
