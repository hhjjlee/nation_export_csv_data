package com.photorenamer.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photorenamer.app.gemini.GeminiClient
import com.photorenamer.app.gemini.GeminiModelInfo
import com.photorenamer.app.rename.messageKo
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.AppSettings
import com.photorenamer.app.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(private val repo: SettingsRepository) : ViewModel() {
    val settings: StateFlow<AppSettings> = repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    /** 키가 저장되어 있는 엔진들. 키 자체는 화면에 다시 보여 주지 않는다. */
    val storedKeys: StateFlow<Set<ApiKeyType>> = repo.settings
        .map { ApiKeyType.entries.filter { t -> repo.apiKey(t) != null }.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val geminiModels = MutableStateFlow<List<GeminiModelInfo>>(emptyList())
    val message = MutableStateFlow<String?>(null)

    fun update(f: (AppSettings) -> AppSettings) {
        viewModelScope.launch { repo.update(f) }
    }

    fun saveKey(t: ApiKeyType, value: String?) {
        viewModelScope.launch {
            try {
                repo.setApiKey(t, value)
                message.value = if (value.isNullOrBlank()) "키를 지웠어요." else "키를 저장했어요."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 폰의 키 저장소가 암호화에 실패하는 경우가 드물게 있다. 앱이 죽지 않게 하고 알려 준다.
                message.value = "키를 저장하지 못했어요. 폰을 다시 시작한 뒤 한 번 더 시도해 주세요."
            }
        }
    }

    fun loadGeminiModels() {
        viewModelScope.launch {
            val key = repo.apiKey(ApiKeyType.GEMINI)
            if (key == null) {
                message.value = "먼저 Gemini API 키를 저장해 주세요."
                return@launch
            }
            try {
                geminiModels.value = GeminiClient(key).listModels()
                if (geminiModels.value.isEmpty()) message.value = "쓸 수 있는 모델이 없어요."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = "모델 목록을 불러오지 못했어요. ${e.messageKo()}"
            }
        }
    }
}
