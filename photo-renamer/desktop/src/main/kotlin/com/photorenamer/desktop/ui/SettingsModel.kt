package com.photorenamer.desktop.ui

import com.photorenamer.app.gemini.GeminiClient
import com.photorenamer.app.gemini.GeminiModelInfo
import com.photorenamer.app.learn.TitleRules
import com.photorenamer.app.rename.messageKo
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.AppSettings
import com.photorenamer.desktop.shell.SendTo
import com.photorenamer.desktop.store.DesktopSettings
import java.nio.file.Path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * 설정 화면의 흐름. 바꾼 것은 곧바로 설정 파일에 저장된다.
 * 일을 시키는 함수는 그 일을 돌려줘서, 끝나기를 기다릴 수 있다(테스트가 쓴다).
 */
class SettingsModel(
    private val settings: DesktopSettings,
    private val sendTo: SendTo?,
    private val scope: CoroutineScope,
    /** 설정과 기록을 두는 폴더. 화면에 알려 준다. */
    val dataDir: Path? = null,
    private val listGeminiModels: suspend (apiKey: String) -> List<GeminiModelInfo> = { GeminiClient(it).listModels() },
) {
    val state: StateFlow<AppSettings> = settings.settings

    /** 키를 다음에 켤 때도 기억하는지. 아니면(암호화할 수 없는 곳) 이번 실행 동안만 쓴다. */
    val keepsKeys: Boolean = settings.keepsKeys

    /** 키가 저장되어 있는 엔진들. 키 자체는 화면에 다시 보여 주지 않는다. */
    val storedKeys = MutableStateFlow(runBlocking { readStoredKeys() })

    val geminiModels = MutableStateFlow<List<GeminiModelInfo>>(emptyList())

    /** 탐색기 "보내기" 메뉴를 쓸 수 있는 곳인지, 그리고 지금 들어 있는지. */
    val sendToAvailable: Boolean = sendTo != null
    val sendToOn = MutableStateFlow(sendTo?.installed() == true)

    /** 한 번 보여 주고 지우는 안내 문구. */
    val message = MutableStateFlow<String?>(null)

    fun update(f: (AppSettings) -> AppSettings): Job = scope.launch {
        try {
            settings.update(f)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message.value = "설정을 저장하지 못했어요. ${e.messageKo()}"
        }
    }

    /** 키를 저장한다. [value]가 비어 있으면 지운다. */
    fun saveKey(t: ApiKeyType, value: String?): Job = scope.launch {
        try {
            settings.setApiKey(t, value)
            message.value = if (value.isNullOrBlank()) "키를 지웠어요." else "키를 저장했어요."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 윈도우의 암호화가 실패하거나 파일을 쓸 수 없는 드문 경우. 키는 어디에도 남기지 않는다.
            message.value = "키를 저장하지 못했어요. 프로그램을 다시 켠 뒤 한 번 더 시도해 주세요."
        }
        storedKeys.value = readStoredKeys()
    }

    fun loadGeminiModels(): Job = scope.launch {
        val key = settings.apiKey(ApiKeyType.GEMINI)
        if (key == null) {
            message.value = "먼저 Gemini API 키를 저장해 주세요."
            return@launch
        }
        try {
            geminiModels.value = listGeminiModels(key)
            if (geminiModels.value.isEmpty()) message.value = "쓸 수 있는 모델이 없어요."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message.value = "모델 목록을 불러오지 못했어요. ${e.messageKo()}"
        }
    }

    /** 탐색기 "보내기" 메뉴에 넣거나 뺀다. */
    fun setSendTo(on: Boolean): Job = scope.launch {
        val target = sendTo ?: return@launch
        val ok = withContext(Dispatchers.IO) {
            if (on) target.install() else target.remove()
            target.installed() == on
        }
        sendToOn.value = withContext(Dispatchers.IO) { target.installed() }
        if (!ok) message.value = if (on) "'보내기' 메뉴에 넣지 못했어요." else "'보내기' 메뉴에서 빼지 못했어요."
    }

    // ── 이름 규칙 ─────────────────────────────────────────────

    fun addRule(text: String): Job = update { it.copy(titleRules = TitleRules.add(it.titleRules, listOf(text))) }

    /** 규칙 [old]를 [text]로 고친다. 그 사이 목록이 달라졌을 수 있으니 저장할 때 자리를 다시 찾는다. */
    fun replaceRule(old: String, text: String): Job = update { s ->
        val i = s.titleRules.indexOf(old)
        if (i < 0) s else s.copy(titleRules = TitleRules.replace(s.titleRules, i, text))
    }

    fun removeRule(rule: String): Job = update { s -> s.copy(titleRules = TitleRules.remove(s.titleRules, s.titleRules.indexOf(rule))) }

    private suspend fun readStoredKeys(): Set<ApiKeyType> = ApiKeyType.entries.filter { settings.apiKey(it) != null }.toSet()
}
