package com.subtitlemaker.app.settings

import com.subtitlemaker.app.gemini.GeminiModelChooser
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.SubtitleStyle
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.transcribe.WhisperModel
import com.subtitlemaker.app.translate.TranslatorId
import com.subtitlemaker.app.ui.HomeView
import com.subtitlemaker.app.ui.JobSort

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
    /** 자막이 완성되면 자막 입힌 동영상도 자동으로 만든다([defaultMode]로). */
    val autoBurnIn: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** 자막 크기·위치·글꼴(미리보기와 자막 입힌 동영상 모두). */
    val subtitleStyle: SubtitleStyle = SubtitleStyle(),
    /** 자막 입힌 동영상이 만들어지면 원본 동영상을 지운다(안드로이드 확인 창을 거친다). */
    val deleteOriginalAfterBurn: Boolean = false,
    /** "동영상 가져오기"에서 고정한 곳([com.subtitlemaker.app.share.VideoSource.key]), 고정한 순서대로. */
    val pinnedSources: List<String> = emptyList(),
    /** "동영상 가져오기"에 직접 추가한 앱의 패키지 이름. */
    val addedApps: List<String> = emptyList(),
    val homeView: HomeView = HomeView.LIST,
    val homeSort: JobSort = JobSort.NEWEST,
    /** 동시에 만들 자막 수(1~4). 폰 안에서 받아쓰기일 때는 늘 하나씩. */
    val parallelJobs: Int = 2,
    /** 작업 목록 첫 안내(길게 누르기·밀어서 지우기)를 닫았다. */
    val homeTipSeen: Boolean = false,
    /** 캡처·GIF·편집한 동영상에 자막을 넣을지(마지막으로 고른 값). */
    val toolSubtitles: Boolean = true,
)

enum class ApiKeyType { GEMINI, CLAUDE, GROQ }

val CLAUDE_MODELS = listOf("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5")
