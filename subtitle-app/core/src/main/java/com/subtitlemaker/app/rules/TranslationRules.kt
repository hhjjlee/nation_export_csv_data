package com.subtitlemaker.app.rules

/** 번역 말투. AUTO면 화자 관계를 보고 AI가 고른다. */
enum class TranslationTone { AUTO, POLITE, CASUAL }

/** 번역할 때 AI에게 함께 주는 규칙(새로 만드는 자막부터 적용). */
data class TranslationRules(
    val tone: TranslationTone = TranslationTone.AUTO,
    /** 한 줄에 하나씩 "원문 = 번역". */
    val glossary: String = "",
    /** 그 밖의 부탁(예: 욕설은 순화). */
    val note: String = "",
) {
    val entries: List<RulePair> get() = RuleLines.parse(glossary).take(MAX_GLOSSARY)
    val cleanNote: String get() = note.trim().take(MAX_NOTE)
    val isEmpty: Boolean get() = tone == TranslationTone.AUTO && entries.isEmpty() && cleanNote.isEmpty()

    companion object {
        const val MAX_GLOSSARY = 200
        const val MAX_NOTE = 1000
    }
}
