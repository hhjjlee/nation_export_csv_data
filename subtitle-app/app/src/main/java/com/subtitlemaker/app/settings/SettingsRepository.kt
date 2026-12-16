package com.subtitlemaker.app.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.SubtitleStyle
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.transcribe.WhisperModel
import com.subtitlemaker.app.translate.TranslatorId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** 설정과 API 키. API 키는 [SecretCipher]로 암호화해서만 저장한다. */
class SettingsRepository(private val store: DataStore<Preferences>, private val cipher: SecretCipher) {
    val settings: Flow<AppSettings> = store.data.map { it.toSettings() }

    suspend fun update(f: (AppSettings) -> AppSettings) {
        store.edit { prefs -> f(prefs.toSettings()).writeTo(prefs) }
    }

    /** 저장된 키. 없거나 복호화할 수 없으면(예: 키 저장소가 초기화됨) null. */
    suspend fun apiKey(t: ApiKeyType): String? {
        val enc = store.data.first()[keyOf(t)] ?: return null
        return runCatching { cipher.decrypt(enc) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    suspend fun setApiKey(t: ApiKeyType, value: String?) {
        val v = value?.trim()
        store.edit { prefs ->
            if (v.isNullOrEmpty()) prefs.remove(keyOf(t)) else prefs[keyOf(t)] = cipher.encrypt(v)
        }
    }

    private fun keyOf(t: ApiKeyType) = stringPreferencesKey("api_key_" + t.name.lowercase())

    private fun Preferences.toSettings(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            transcriber = enumOr(this[TRANSCRIBER], d.transcriber),
            translator = enumOr(this[TRANSLATOR], d.translator),
            geminiTranscribeModel = this[GEMINI_TRANSCRIBE_MODEL] ?: d.geminiTranscribeModel,
            geminiTranslateModel = this[GEMINI_TRANSLATE_MODEL] ?: d.geminiTranslateModel,
            claudeModel = this[CLAUDE_MODEL] ?: d.claudeModel,
            localModel = enumOr(this[LOCAL_MODEL], d.localModel),
            sourceLanguage = this[SOURCE_LANGUAGE]?.takeIf { it.isNotBlank() },
            defaultMode = enumOr(this[DEFAULT_MODE], d.defaultMode),
            groqBaseUrl = this[GROQ_BASE_URL] ?: d.groqBaseUrl,
            groqModel = this[GROQ_MODEL] ?: d.groqModel,
            videoSource = this[VIDEO_SOURCE]?.takeIf { it.isNotBlank() },
            autoBurnIn = this[AUTO_BURN_IN] ?: d.autoBurnIn,
            theme = enumOr(this[THEME], d.theme),
            subtitleStyle = SubtitleStyle.decode(this[SUBTITLE_STYLE]),
            deleteOriginalAfterBurn = this[DELETE_ORIGINAL] ?: d.deleteOriginalAfterBurn,
            pinnedSources = lines(this[PINNED_SOURCES]),
            addedApps = lines(this[ADDED_APPS]),
            homeView = enumOr(this[HOME_VIEW], d.homeView),
            homeSort = enumOr(this[HOME_SORT], d.homeSort),
            parallelJobs = this[PARALLEL_JOBS] ?: d.parallelJobs,
            homeTipSeen = this[HOME_TIP_SEEN] ?: d.homeTipSeen,
            toolSubtitles = this[TOOL_SUBTITLES] ?: d.toolSubtitles,
        )
    }

    private fun AppSettings.writeTo(p: MutablePreferences) {
        p[TRANSCRIBER] = transcriber.name
        p[TRANSLATOR] = translator.name
        p[GEMINI_TRANSCRIBE_MODEL] = geminiTranscribeModel
        p[GEMINI_TRANSLATE_MODEL] = geminiTranslateModel
        p[CLAUDE_MODEL] = claudeModel
        p[LOCAL_MODEL] = localModel.name
        sourceLanguage.let { if (it.isNullOrBlank()) p.remove(SOURCE_LANGUAGE) else p[SOURCE_LANGUAGE] = it }
        p[DEFAULT_MODE] = defaultMode.name
        p[GROQ_BASE_URL] = groqBaseUrl
        p[GROQ_MODEL] = groqModel
        videoSource.let { if (it.isNullOrBlank()) p.remove(VIDEO_SOURCE) else p[VIDEO_SOURCE] = it }
        p[AUTO_BURN_IN] = autoBurnIn
        p[THEME] = theme.name
        p[SUBTITLE_STYLE] = subtitleStyle.encode()
        p[DELETE_ORIGINAL] = deleteOriginalAfterBurn
        p[PINNED_SOURCES] = pinnedSources.joinToString("\n")
        p[ADDED_APPS] = addedApps.joinToString("\n")
        p[HOME_VIEW] = homeView.name
        p[HOME_SORT] = homeSort.name
        p[PARALLEL_JOBS] = parallelJobs
        p[HOME_TIP_SEEN] = homeTipSeen
        p[TOOL_SUBTITLES] = toolSubtitles
    }

    private fun lines(text: String?): List<String> = text?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    private inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback

    private companion object {
        val TRANSCRIBER = stringPreferencesKey("transcriber")
        val TRANSLATOR = stringPreferencesKey("translator")
        val GEMINI_TRANSCRIBE_MODEL = stringPreferencesKey("gemini_transcribe_model")
        val GEMINI_TRANSLATE_MODEL = stringPreferencesKey("gemini_translate_model")
        val CLAUDE_MODEL = stringPreferencesKey("claude_model")
        val LOCAL_MODEL = stringPreferencesKey("local_model")
        val SOURCE_LANGUAGE = stringPreferencesKey("source_language")
        val DEFAULT_MODE = stringPreferencesKey("default_mode")
        val GROQ_BASE_URL = stringPreferencesKey("groq_base_url")
        val GROQ_MODEL = stringPreferencesKey("groq_model")
        val VIDEO_SOURCE = stringPreferencesKey("video_source")
        val AUTO_BURN_IN = booleanPreferencesKey("auto_burn_in")
        val THEME = stringPreferencesKey("theme")
        val SUBTITLE_STYLE = stringPreferencesKey("subtitle_style")
        val DELETE_ORIGINAL = booleanPreferencesKey("delete_original_after_burn")
        val PINNED_SOURCES = stringPreferencesKey("pinned_sources")
        val ADDED_APPS = stringPreferencesKey("added_apps")
        val HOME_VIEW = stringPreferencesKey("home_view")
        val HOME_SORT = stringPreferencesKey("home_sort")
        val PARALLEL_JOBS = intPreferencesKey("parallel_jobs")
        val HOME_TIP_SEEN = booleanPreferencesKey("home_tip_seen")
        val TOOL_SUBTITLES = booleanPreferencesKey("tool_subtitles")
    }
}
