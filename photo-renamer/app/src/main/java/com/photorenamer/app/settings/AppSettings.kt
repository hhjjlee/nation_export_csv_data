package com.photorenamer.app.settings

import com.photorenamer.app.naming.DateSource
import com.photorenamer.app.naming.DateStyle
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.naming.NameRules

enum class ApiKeyType { GEMINI, CLAUDE }

/** 제목을 짓는 AI 엔진. */
enum class Engine(val label: String, val company: String, val keyType: ApiKeyType) {
    GEMINI("Gemini", "Google", ApiKeyType.GEMINI),
    CLAUDE("Claude", "Anthropic", ApiKeyType.CLAUDE),
}

data class AppSettings(
    val engine: Engine = Engine.GEMINI,
    val geminiModel: String = "gemini-flash-latest",
    val claudeModel: String = "claude-opus-5-5",
    val pattern: NamePattern = NamePattern.TITLE_DATE,
    val dateStyle: DateStyle = DateStyle.DASHED,
    val dateSource: DateSource = DateSource.FILE,
    /** AI에게 덧붙일 한두 줄. 비어 있으면 보내지 않는다. */
    val extraInstruction: String = "",
    /** "허용 창을 없앨 수 있다"는 안내를 이미 한 번 보여 줬는지. */
    val consentHintSeen: Boolean = false,
    /** 사용자가 저장해 둔 이름 규칙. 제목을 지을 때 AI에게 함께 전달한다. 폰 안에만 저장한다. */
    val titleRules: List<String> = emptyList(),
) {
    val rules: NameRules get() = NameRules(pattern, dateStyle, dateSource)
}

val CLAUDE_MODELS = listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5")
