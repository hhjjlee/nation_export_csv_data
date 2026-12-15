package com.photorenamer.app.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.photorenamer.app.learn.TitleRuleStore
import com.photorenamer.app.learn.TitleRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** 설정과 API 키. API 키는 [SecretCipher]로 암호화해서만 저장한다. */
class SettingsRepository(private val store: DataStore<Preferences>, private val cipher: SecretCipher) : SettingsSource, TitleRuleStore {
    override val settings: Flow<AppSettings> = store.data.map { it.toSettings() }

    suspend fun update(f: (AppSettings) -> AppSettings) {
        store.edit { prefs -> f(prefs.toSettings()).writeTo(prefs) }
    }

    override suspend fun titleRules(): List<String> = store.data.first().toSettings().titleRules

    override suspend fun addTitleRules(rules: List<String>): Int {
        var added = 0
        update { s ->
            val next = TitleRules.add(s.titleRules, rules)
            added = next.size - s.titleRules.size
            s.copy(titleRules = next)
        }
        return added
    }

    /** 저장된 키. 없거나 복호화할 수 없으면(예: 키 저장소가 초기화됨) null. */
    override suspend fun apiKey(t: ApiKeyType): String? {
        val enc = store.data.first()[keyOf(t)] ?: return null
        // 폰의 키 저장소를 거치는 일은 느릴 수 있다. 사진마다 한 번씩 부르므로 화면을 그리는 스레드를 막지 않게 한다.
        return withContext(Dispatchers.IO) { runCatching { cipher.decrypt(enc) }.getOrNull() }?.takeIf { it.isNotBlank() }
    }

    suspend fun setApiKey(t: ApiKeyType, value: String?) {
        // 키는 눈에 보이는 영문·숫자·기호로만 이루어진다. 붙여 넣다 딸려 온 줄바꿈·공백·보이지 않는 글자는 뺀다.
        val v = value?.filter { it.code in 0x21..0x7e }
        store.edit { prefs ->
            if (v.isNullOrEmpty()) prefs.remove(keyOf(t)) else prefs[keyOf(t)] = cipher.encrypt(v)
        }
    }

    private fun keyOf(t: ApiKeyType) = stringPreferencesKey("api_key_" + t.name.lowercase())

    private fun Preferences.toSettings(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            engine = enumOr(this[ENGINE], d.engine),
            geminiModel = this[GEMINI_MODEL]?.takeIf { it.isNotBlank() } ?: d.geminiModel,
            claudeModel = this[CLAUDE_MODEL]?.takeIf { it.isNotBlank() } ?: d.claudeModel,
            pattern = enumOr(this[PATTERN], d.pattern),
            dateStyle = enumOr(this[DATE_STYLE], d.dateStyle),
            dateSource = enumOr(this[DATE_SOURCE], d.dateSource),
            extraInstruction = this[EXTRA_INSTRUCTION] ?: d.extraInstruction,
            consentHintSeen = this[CONSENT_HINT_SEEN] ?: d.consentHintSeen,
            titleRules = readRules(this[TITLE_RULES]),
        )
    }

    private fun AppSettings.writeTo(p: MutablePreferences) {
        p[ENGINE] = engine.name
        p[GEMINI_MODEL] = geminiModel
        p[CLAUDE_MODEL] = claudeModel
        p[PATTERN] = pattern.name
        p[DATE_STYLE] = dateStyle.name
        p[DATE_SOURCE] = dateSource.name
        p[EXTRA_INSTRUCTION] = extraInstruction
        p[CONSENT_HINT_SEEN] = consentHintSeen
        p[TITLE_RULES] = JsonArray(TitleRules.sanitize(titleRules).map { JsonPrimitive(it) }).toString()
    }

    /** 저장된 글(JSON 목록)을 규칙 목록으로 읽는다. 읽을 수 없으면 규칙이 없는 것으로 친다. */
    private fun readRules(stored: String?): List<String> {
        if (stored.isNullOrBlank()) return emptyList()
        val array = runCatching { Json.parseToJsonElement(stored) as? JsonArray }.getOrNull() ?: return emptyList()
        return TitleRules.sanitize(array.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content })
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback

    private companion object {
        val ENGINE = stringPreferencesKey("engine")
        val GEMINI_MODEL = stringPreferencesKey("gemini_model")
        val CLAUDE_MODEL = stringPreferencesKey("claude_model")
        val PATTERN = stringPreferencesKey("pattern")
        val DATE_STYLE = stringPreferencesKey("date_style")
        val DATE_SOURCE = stringPreferencesKey("date_source")
        val EXTRA_INSTRUCTION = stringPreferencesKey("extra_instruction")
        val CONSENT_HINT_SEEN = booleanPreferencesKey("consent_hint_seen")
        val TITLE_RULES = stringPreferencesKey("title_rules")
    }
}
