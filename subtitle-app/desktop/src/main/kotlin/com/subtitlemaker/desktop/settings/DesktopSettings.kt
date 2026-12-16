package com.subtitlemaker.desktop.settings

import com.subtitlemaker.app.gemini.GeminiModelChooser
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.settings.ThemeMode
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.translate.TranslatorId
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** PC판에만 있는 설정. */
data class DesktopPrefs(
    /** SRT·자막 입힌 동영상을 둘 폴더. null이면 원본 동영상과 같은 폴더. */
    val outputDir: String? = null,
    /** 자막이 완성되면 SRT를 바로 저장한다(기본 자막 종류로). */
    val autoSaveSrt: Boolean = true,
)

/**
 * 설정을 JSON 파일 하나에 저장한다. API 키는 [box]로 잠가 둔다(파일에 평문이 남지 않는다).
 * PC에는 아직 PC 안 받아쓰기(whisper)가 없어서, 그 설정이 들어오면 Gemini로 바꾼다.
 */
class DesktopSettings(private val file: File, private val box: SecretBox) {
    private val lock = Mutex()
    private var stored: Stored = load()
    private val _settings = MutableStateFlow(stored.toSettings())
    private val _desktop = MutableStateFlow(stored.toPrefs())
    val settings: StateFlow<AppSettings> = _settings
    val desktop: StateFlow<DesktopPrefs> = _desktop

    fun current(): AppSettings = _settings.value

    suspend fun update(f: (AppSettings) -> AppSettings) = lock.withLock {
        save(stored.withSettings(sanitize(f(_settings.value))))
    }

    suspend fun updateDesktop(f: (DesktopPrefs) -> DesktopPrefs) = lock.withLock {
        val next = f(_desktop.value)
        save(stored.copy(outputDir = next.outputDir?.takeIf { it.isNotBlank() }, autoSaveSrt = next.autoSaveSrt))
    }

    fun apiKey(type: ApiKeyType): String? = stored.keys[type.name]?.let(box::open)?.takeIf { it.isNotBlank() }

    fun hasKey(type: ApiKeyType): Boolean = apiKey(type) != null

    /** 빈 값이나 null이면 지운다. */
    suspend fun setApiKey(type: ApiKeyType, key: String?) = lock.withLock {
        val clean = key?.trim().orEmpty()
        val keys = if (clean.isEmpty()) stored.keys - type.name else stored.keys + (type.name to box.seal(clean))
        save(stored.copy(keys = keys))
    }

    private suspend fun save(next: Stored) {
        stored = next
        _settings.value = next.toSettings()
        _desktop.value = next.toPrefs()
        withContext(NonCancellable + Dispatchers.IO) {
            try {
                file.parentFile?.mkdirs()
                val tmp = File(file.path + ".tmp")
                tmp.writeText(JSON.encodeToString(Stored.serializer(), next))
                // 원자적으로 교체한다(Windows에서는 대상 파일이 있으면 renameTo가 실패하므로).
                try {
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: Exception) {
                    // ATOMIC_MOVE를 지원하지 않는 파일 시스템이면 보통 교체로 되돌린다.
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } catch (_: IOException) {
            }
        }
    }

    private fun load(): Stored = try {
        if (file.isFile) JSON.decodeFromString(Stored.serializer(), file.readText()) else Stored()
    } catch (_: Exception) {
        Stored()
    }

    @Serializable
    private data class Stored(
        val transcriber: String = TranscriberId.GEMINI.name,
        val translator: String = TranslatorId.GEMINI.name,
        val geminiTranscribeModel: String = GeminiModelChooser.DEFAULT,
        val geminiTranslateModel: String = GeminiModelChooser.DEFAULT,
        val claudeModel: String = AppSettings().claudeModel,
        val sourceLanguage: String? = null,
        val defaultMode: String = SubtitleMode.KOREAN.name,
        val groqBaseUrl: String = AppSettings().groqBaseUrl,
        val groqModel: String = AppSettings().groqModel,
        val autoBurnIn: Boolean = false,
        val theme: String = ThemeMode.SYSTEM.name,
        val outputDir: String? = null,
        val autoSaveSrt: Boolean = true,
        val keys: Map<String, String> = emptyMap(),
    ) {
        fun toSettings(): AppSettings = sanitize(
            AppSettings(
                transcriber = enumOr(transcriber, TranscriberId.GEMINI),
                translator = enumOr(translator, TranslatorId.GEMINI),
                geminiTranscribeModel = geminiTranscribeModel,
                geminiTranslateModel = geminiTranslateModel,
                claudeModel = claudeModel,
                sourceLanguage = sourceLanguage?.takeIf { it.isNotBlank() },
                defaultMode = enumOr(defaultMode, SubtitleMode.KOREAN),
                groqBaseUrl = groqBaseUrl,
                groqModel = groqModel,
                autoBurnIn = autoBurnIn,
                theme = enumOr(theme, ThemeMode.SYSTEM),
            ),
        )

        fun toPrefs() = DesktopPrefs(outputDir, autoSaveSrt)

        fun withSettings(s: AppSettings) = copy(
            transcriber = s.transcriber.name, translator = s.translator.name, geminiTranscribeModel = s.geminiTranscribeModel,
            geminiTranslateModel = s.geminiTranslateModel, claudeModel = s.claudeModel, sourceLanguage = s.sourceLanguage,
            defaultMode = s.defaultMode.name, groqBaseUrl = s.groqBaseUrl, groqModel = s.groqModel, autoBurnIn = s.autoBurnIn,
            theme = s.theme.name,
        )
    }

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true; prettyPrint = true }

        fun sanitize(s: AppSettings): AppSettings = if (s.transcriber == TranscriberId.LOCAL) s.copy(transcriber = TranscriberId.GEMINI) else s

        inline fun <reified E : Enum<E>> enumOr(name: String, default: E): E = enumValues<E>().firstOrNull { it.name == name } ?: default
    }
}
