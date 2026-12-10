package com.subtitlemaker.app.settings

import com.subtitlemaker.app.gemini.GeminiModelChooser
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.transcribe.WhisperModel
import com.subtitlemaker.app.translate.TranslatorId

data class AppSettings(
    val transcriber: TranscriberId = TranscriberId.GEMINI,
    val translator: TranslatorId = TranslatorId.GEMINI,
    val geminiTranscribeModel: String = GeminiModelChooser.DEFAULT,
    val geminiTranslateModel: String = GeminiModelChooser.DEFAULT,
    val claudeModel: String = "claude-opus-5-5",
    val localModel: WhisperModel = WhisperModel.BASE,
    /** ISO 639-1 코드. null이면 자동 감지. */
    val sourceLanguage: String? = null,
    val defaultMode: SubtitleMode = SubtitleMode.KOREAN,
    val groqBaseUrl: String = "https://api.groq.com/openai/v1/",
    val groqModel: String = "whisper-large-v3-turbo",
    /** 마지막으로 동영상을 가져온 곳([com.subtitlemaker.app.share.VideoSource.key]). 목록 맨 앞에 둔다. */
    val videoSource: String? = null,
)

enum class ApiKeyType { GEMINI, CLAUDE, GROQ }

val CLAUDE_MODELS = listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5")
