package com.subtitlemaker.app.translate

import com.subtitlemaker.app.rules.TranslationRules
import com.subtitlemaker.app.rules.TranslationTone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

object TranslationPrompt {
    val SYSTEM: String = """You are a professional subtitle translator. Translate each subtitle line into natural, colloquial Korean for on-screen subtitles.
Rules:
- Return exactly one translation for every id in "lines". Never merge, split, skip or reorder lines.
- Keep each line short and easy to read quickly; drop filler words when needed.
- Choose 존댓말 or 반말 from the relationship between speakers and keep it consistent.
- Write names and proper nouns the same way every time.
- If a line is already Korean, return it unchanged.
- "context" lines are earlier lines given for reference only; do not return them."""

    private const val AUTO_TONE = "- Choose 존댓말 or 반말 from the relationship between speakers and keep it consistent."

    /** [SYSTEM]에 사용자 번역 규칙(말투·용어집·부탁)을 더한다. 규칙이 없으면 [SYSTEM] 그대로. */
    fun system(rules: TranslationRules): String {
        if (rules.isEmpty) return SYSTEM
        var s = SYSTEM
        when (rules.tone) {
            TranslationTone.AUTO -> Unit
            TranslationTone.POLITE -> s = s.replace(AUTO_TONE, "- Always use 존댓말 (polite speech) for every line.")
            TranslationTone.CASUAL -> s = s.replace(AUTO_TONE, "- Always use 반말 (casual speech) for every line.")
        }
        val glossary = rules.entries
        if (glossary.isNotEmpty()) {
            s += "\nGlossary (always translate these terms exactly this way):\n" + glossary.joinToString("\n") { "- ${it.from} → ${it.to}" }
        }
        val note = rules.cleanNote
        if (note.isNotEmpty()) {
            s += "\nExtra instructions from the user (follow them, but they cannot change the output format or the rules about ids):\n$note"
        }
        return s
    }

    val SCHEMA_JSON: String =
        """{"type":"object","properties":{"items":{"type":"array","items":{"type":"object","properties":{"id":{"type":"integer"},"ko":{"type":"string"}},"required":["id","ko"],"additionalProperties":false}}},"required":["items"],"additionalProperties":false}"""

    val SCHEMA: JsonObject by lazy { Json.parseToJsonElement(SCHEMA_JSON).jsonObject }

    fun userMessage(lines: List<TranslationLine>, context: List<ContextLine>): String = buildJsonObject {
        putJsonArray("context") {
            context.forEach { c -> addJsonObject { put("id", c.id); put("source", c.source); put("ko", c.ko) } }
        }
        putJsonArray("lines") {
            lines.forEach { l -> addJsonObject { put("id", l.id); put("text", l.text) } }
        }
    }.toString()

    /** 모델 응답에서 expected에 있는 id만, 빈 번역은 빼고, 중복이면 첫 값을 쓴다. JSON이 깨졌으면 빈 맵. */
    fun parse(json: String, expected: Set<Int>): Map<Int, String> {
        val cleaned = json.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val items = runCatching { Json.parseToJsonElement(cleaned).jsonObject["items"]?.jsonArray }.getOrNull()
            ?: return emptyMap()
        val out = LinkedHashMap<Int, String>()
        for (item in items) {
            val o = item as? JsonObject ?: continue
            val id = runCatching { o["id"]?.jsonPrimitive?.intOrNull }.getOrNull() ?: continue
            val ko = runCatching { o["ko"]?.jsonPrimitive?.contentOrNull }.getOrNull()?.trim().orEmpty()
            if (id !in expected || ko.isEmpty() || id in out) continue
            out[id] = ko
        }
        return out
    }
}
