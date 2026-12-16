package com.photorenamer.desktop.store

import com.photorenamer.app.learn.TitleRuleStore
import com.photorenamer.app.learn.TitleRules
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.AppSettings
import com.photorenamer.app.settings.SecretCipher
import com.photorenamer.app.settings.SettingsSource
import java.nio.file.Path
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * PC의 설정 파일(settings.json). API 키는 [cipher]로 암호화한 글로만 파일에 쓴다.
 * [cipher]가 없으면(윈도우의 암호화 기능을 쓸 수 없는 곳) 키를 파일에 쓰지 않고 이번 실행 동안만 기억한다.
 */
class DesktopSettings(
    private val file: Path,
    private val cipher: SecretCipher?,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : SettingsSource, TitleRuleStore {
    /** 파일에 들어가는 것 전부. [keys]는 암호화된 글이다. */
    private data class Stored(val settings: AppSettings = AppSettings(), val keys: Map<ApiKeyType, String> = emptyMap(), val lastFolder: String? = null)

    private val lock = Mutex()

    /** 파일은 있는데 읽지 못했다. 그 내용을 모르므로, 처음 저장할 때 덮어쓰지 않고 `settings.json.bad`로 치워 둔다. */
    @Volatile
    private var unread = false

    @Volatile
    private var stored: Stored = try {
        JsonFiles.read(file, ::parse) ?: Stored()
    } catch (e: java.io.IOException) {
        unread = true
        Stored()
    }

    /** 암호화할 수 없는 곳에서 이번 실행 동안만 들고 있는 키. */
    private val memoryKeys = java.util.concurrent.ConcurrentHashMap<ApiKeyType, String>()

    private val state = MutableStateFlow(stored.settings)
    override val settings: StateFlow<AppSettings> = state.asStateFlow()

    /** 키를 다음 실행에도 기억하는지. */
    val keepsKeys: Boolean get() = cipher != null

    /** 마지막으로 연 폴더. 다음에 켤 때 다시 보여 준다. */
    val lastFolder: String? get() = stored.lastFolder

    suspend fun update(f: (AppSettings) -> AppSettings) = save { s ->
        val next = f(s.settings)
        s.copy(settings = next.copy(titleRules = TitleRules.sanitize(next.titleRules)))
    }

    suspend fun rememberFolder(path: String?) = save { it.copy(lastFolder = path) }

    override suspend fun titleRules(): List<String> = stored.settings.titleRules

    override suspend fun addTitleRules(rules: List<String>): Int {
        var added = 0
        update { s ->
            val next = TitleRules.add(s.titleRules, rules)
            added = next.size - s.titleRules.size
            s.copy(titleRules = next)
        }
        return added
    }

    /** 저장된 키. 없거나 풀 수 없으면(예: 다른 PC나 다른 계정에서 암호화한 값) null. */
    override suspend fun apiKey(t: ApiKeyType): String? {
        val c = cipher ?: return memoryKeys[t]
        val enc = stored.keys[t] ?: return null
        return withContext(io) { runCatching { c.decrypt(enc) }.getOrNull() }?.takeIf { it.isNotBlank() }
    }

    /** 키를 저장한다. 비어 있으면 지운다. 암호화하지 못하면 예외가 나가고 아무것도 바뀌지 않는다. */
    suspend fun setApiKey(t: ApiKeyType, value: String?) {
        // 키는 눈에 보이는 영문·숫자·기호로만 이루어진다. 붙여 넣다 딸려 온 줄바꿈·공백·보이지 않는 글자는 뺀다.
        val v = value?.filter { it.code in 0x21..0x7e }
        val c = cipher
        if (c == null) {
            if (v.isNullOrEmpty()) memoryKeys.remove(t) else memoryKeys[t] = v
            return
        }
        save { s -> s.copy(keys = if (v.isNullOrEmpty()) s.keys - t else s.keys + (t to c.encrypt(v))) }
    }

    private suspend fun save(change: (Stored) -> Stored) = lock.withLock {
        withContext(io) {
            val next = change(stored)
            if (unread) {
                JsonFiles.keepAside(file)
                unread = false
            }
            JsonFiles.write(file, toJson(next).toString())
            stored = next
            state.value = next.settings
        }
    }

    private fun toJson(s: Stored): JsonObject = buildJsonObject {
        put("version", 1)
        put("engine", s.settings.engine.name)
        put("geminiModel", s.settings.geminiModel)
        put("claudeModel", s.settings.claudeModel)
        put("pattern", s.settings.pattern.name)
        put("dateStyle", s.settings.dateStyle.name)
        put("dateSource", s.settings.dateSource.name)
        put("extraInstruction", s.settings.extraInstruction)
        putJsonArray("titleRules") { s.settings.titleRules.forEach { add(JsonPrimitive(it)) } }
        putJsonObject("keys") { s.keys.forEach { (t, enc) -> put(t.name.lowercase(Locale.ROOT), enc) } }
        s.lastFolder?.let { put("lastFolder", it) }
    }

    /** 모르는 값·빠진 값은 기본값으로 읽는다. JSON 자체가 아니면 예외(→ 파일을 치워 둔다). */
    private fun parse(text: String): Stored {
        val o = Json.parseToJsonElement(text).jsonObject
        fun text(name: String): String? = (o[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val d = AppSettings()
        val rules = (o["titleRules"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        val keys = (o["keys"] as? JsonObject).orEmpty().mapNotNull { (name, value) ->
            val type = ApiKeyType.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
            val enc = (value as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (type != null && !enc.isNullOrEmpty()) type to enc else null
        }.toMap()
        return Stored(
            settings = AppSettings(
                engine = enumOr(text("engine"), d.engine),
                geminiModel = text("geminiModel")?.takeIf { it.isNotBlank() } ?: d.geminiModel,
                claudeModel = text("claudeModel")?.takeIf { it.isNotBlank() } ?: d.claudeModel,
                pattern = enumOr(text("pattern"), d.pattern),
                dateStyle = enumOr(text("dateStyle"), d.dateStyle),
                dateSource = enumOr(text("dateSource"), d.dateSource),
                extraInstruction = text("extraInstruction") ?: d.extraInstruction,
                titleRules = TitleRules.sanitize(rules),
            ),
            keys = keys,
            lastFolder = text("lastFolder")?.takeIf { it.isNotBlank() },
        )
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T = enumValues<T>().firstOrNull { it.name == name } ?: fallback
}
