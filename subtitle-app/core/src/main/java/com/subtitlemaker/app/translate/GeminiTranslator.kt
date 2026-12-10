package com.subtitlemaker.app.translate

import com.subtitlemaker.app.gemini.GeminiClient
import com.subtitlemaker.app.gemini.GeminiModelChooser
import com.subtitlemaker.app.gemini.GeminiPart
import com.subtitlemaker.app.net.withRetry

class GeminiTranslator(
    private val client: GeminiClient,
    model: String,
    onModelReplaced: suspend (String) -> Unit = {},
) : Translator {
    private val chooser = GeminiModelChooser(model, listModels = { client.listModels().map { it.id } }) { _, new -> onModelReplaced(new) }

    override suspend fun translate(lines: List<TranslationLine>, context: List<ContextLine>): TranslationResult {
        val message = TranslationPrompt.userMessage(lines, context)
        val result = chooser.run { model ->
            withRetry { client.generateJson(model, TranslationPrompt.SYSTEM, listOf(GeminiPart.Text(message)), TranslationPrompt.SCHEMA) }
        }
        return TranslationResult(TranslationPrompt.parse(result.text, lines.mapTo(HashSet()) { it.id }), result.usage)
    }
}
