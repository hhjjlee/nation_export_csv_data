package com.photorenamer.app.learn

import java.util.Locale

/**
 * 사용자가 저장해 둔 "이름 규칙" 목록을 다루는 순수 규칙.
 * 규칙은 AI가 제목을 지을 때 함께 전달되는 한 문장짜리 글이다(예: "영수증은 가게 이름 뒤에 금액을 붙인다").
 */
object TitleRules {
    /** 저장할 수 있는 규칙 수. */
    const val MAX_COUNT = 20

    /** 규칙 하나의 최대 글자 수. */
    const val MAX_LENGTH = 100

    private val WHITESPACE = Regex("\\s+")

    /** AI가 목록처럼 답하며 앞에 붙인 표시(-, •, 1.)를 뗀다. */
    private val LIST_MARKER = Regex("^(?:[-•*·]|\\d{1,2}[.)])\\s+")

    /** 여러 줄·겹친 공백을 한 줄로 정리한다. */
    fun clean(raw: String): String = LIST_MARKER.replace(WHITESPACE.replace(raw, " ").trim(), "").trim()

    /** 정리한 뒤에 내용이 있고 길이 제한 안인지. */
    fun isValid(raw: String): Boolean = clean(raw).let { it.isNotEmpty() && length(it) <= MAX_LENGTH }

    /** 이미 [rules]에 있는 규칙인지(공백·대소문자·끝의 마침표 차이는 같은 것으로 본다). */
    fun contains(rules: List<String>, raw: String): Boolean = key(raw).let { k -> rules.any { key(it) == k } }

    /** [current] 뒤에 [new]를 더한다. 비었거나 너무 길거나 이미 있는 것은 건너뛰고, [MAX_COUNT]개에서 멈춘다. */
    fun add(current: List<String>, new: List<String>): List<String> {
        val result = current.toMutableList()
        val keys = current.mapTo(HashSet()) { key(it) }
        for (raw in new) {
            if (result.size >= MAX_COUNT) break
            if (!isValid(raw)) continue
            val rule = clean(raw)
            if (keys.add(key(rule))) result += rule
        }
        return result
    }

    /** [index]번째 규칙을 고친다. 쓸 수 없는 글이거나 다른 규칙과 같아지면 그대로 둔다. */
    fun replace(current: List<String>, index: Int, raw: String): List<String> {
        if (index !in current.indices || !isValid(raw)) return current
        if (contains(current.filterIndexed { i, _ -> i != index }, raw)) return current
        return current.toMutableList().also { it[index] = clean(raw) }
    }

    fun remove(current: List<String>, index: Int): List<String> = current.filterIndexed { i, _ -> i != index }

    /** 저장소에서 읽은 값을 제한에 맞게 정리한다. */
    fun sanitize(stored: List<String>): List<String> = add(emptyList(), stored)

    fun length(text: String): Int = text.codePointCount(0, text.length)

    private fun key(raw: String): String = clean(raw).lowercase(Locale.ROOT).trimEnd('.', '。', ' ')
}

/** 저장된 이름 규칙을 읽고 더한다. */
interface TitleRuleStore {
    suspend fun titleRules(): List<String>

    /** 새 규칙을 더하고 실제로 더해진 개수를 돌려준다(이미 있거나 자리가 없으면 더해지지 않는다). */
    suspend fun addTitleRules(rules: List<String>): Int
}
