package com.photorenamer.app.gemini

import com.photorenamer.app.model.TokenUsage

sealed interface GeminiPart {
    data class Text(val text: String) : GeminiPart
    data class InlineData(val mimeType: String, val base64: String) : GeminiPart
}

data class GeminiResult(val text: String, val usage: TokenUsage)

data class GeminiModelInfo(val id: String, val displayName: String)
