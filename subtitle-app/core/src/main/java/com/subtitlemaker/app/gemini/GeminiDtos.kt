package com.subtitlemaker.app.gemini

import com.subtitlemaker.app.model.TokenUsage

sealed interface GeminiPart {
    data class Text(val text: String) : GeminiPart
    data class InlineData(val mimeType: String, val base64: String) : GeminiPart
}

data class GeminiResult(val text: String, val usage: TokenUsage, val truncated: Boolean = false)

data class GeminiModelInfo(val id: String, val displayName: String)
