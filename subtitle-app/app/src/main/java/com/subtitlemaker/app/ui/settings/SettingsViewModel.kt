package com.subtitlemaker.app.ui.settings

import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.subtitlemaker.app.App
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.gemini.GeminiClient
import com.subtitlemaker.app.model.SubtitleFont
import com.subtitlemaker.app.ui.SubtitleTypefaces
import com.subtitlemaker.app.gemini.GeminiModelInfo
import com.subtitlemaker.app.pipeline.AndroidPipelineEnv
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.AppSettings
import com.subtitlemaker.app.transcribe.WhisperModel
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(private val app: App) : ViewModel() {
    val settings: StateFlow<AppSettings> = app.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val storedKeys: StateFlow<Set<ApiKeyType>> = app.settings.settings
        .map { ApiKeyType.entries.filter { t -> app.settings.apiKey(t) != null }.toSet() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val geminiModels = MutableStateFlow<List<GeminiModelInfo>>(emptyList())
    val message = MutableStateFlow<String?>(null)

    val downloaded = MutableStateFlow(WhisperModel.entries.filter { app.models.isDownloaded(it) }.toSet())
    val download = MutableStateFlow<Pair<WhisperModel, Float>?>(null)
    private var downloadJob: Job? = null

    val copiesBytes = MutableStateFlow(0L)

    init {
        refreshCopies()
    }

    fun update(f: (AppSettings) -> AppSettings) {
        viewModelScope.launch { app.settings.update(f) }
    }

    fun saveKey(t: ApiKeyType, value: String?) {
        viewModelScope.launch {
            app.settings.setApiKey(t, value)
            message.value = if (value.isNullOrBlank()) "키를 지웠어요." else "키를 저장했어요."
        }
    }

    fun loadGeminiModels() {
        viewModelScope.launch {
            val key = app.settings.apiKey(ApiKeyType.GEMINI)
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
                message.value = "모델 목록을 불러오지 못했어요: ${e.message}"
            }
        }
    }

    fun downloadModel(m: WhisperModel) {
        if (downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch {
            download.value = m to 0f
            try {
                app.models.download(m) { p -> download.value = m to p }
                message.value = "${m.name.lowercase()} 모델을 내려받았어요."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = "모델을 내려받지 못했어요: ${e.message}"
            } finally {
                download.value = null
                downloaded.value = WhisperModel.entries.filter { app.models.isDownloaded(it) }.toSet()
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    fun deleteModel(m: WhisperModel) {
        app.models.delete(m)
        downloaded.value = WhisperModel.entries.filter { app.models.isDownloaded(it) }.toSet()
    }

    fun refreshCopies() {
        viewModelScope.launch {
            copiesBytes.value = withContext(Dispatchers.IO) {
                listOf(AndroidPipelineEnv.videoDir(app), File(app.filesDir, "pcm"))
                    .flatMap { it.listFiles()?.toList().orEmpty() }
                    .sumOf { it.length() }
            }
        }
    }

    /** 찾아 바꾸기 규칙을 완성된 모든 자막에 적용한다. */
    fun applyReplaceRulesToAll() {
        viewModelScope.launch {
            val rules = settings.value.replaceRules
            val done = app.store.observeAll().first().filter { it.stage == Stage.DONE }
            var jobs = 0
            var lines = 0
            try {
                withContext(Dispatchers.IO) {
                    for (j in done) {
                        val r = com.subtitlemaker.app.rules.ReplaceRules.apply(app.store.segments(j.id), rules)
                        if (r.changedLines == 0) continue
                        app.store.replaceSegments(j.id, r.segments)
                        jobs++
                        lines += r.changedLines
                    }
                }
                message.value = if (lines == 0) "규칙에 맞는 말이 없어 고친 자막이 없어요." else "자막 ${jobs}개에서 ${lines}줄을 고쳤어요."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message.value = "자막을 고치지 못했어요: ${e.message}"
            }
        }
    }

    /** SRT 자동 저장 폴더를 정한다(null이면 끈다). 예전 폴더의 권한은 돌려준다. */
    fun setAutoSrtFolder(tree: Uri?) {
        val old = settings.value.autoSrtFolder
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (tree != null) {
            try {
                app.contentResolver.takePersistableUriPermission(tree, flags)
            } catch (_: SecurityException) {
                message.value = "그 폴더는 계속 쓸 수 있는 권한을 받지 못했어요. 다른 폴더를 골라 주세요."
                return
            }
        }
        if (old != null && old != tree?.toString()) {
            try {
                app.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags)
            } catch (_: SecurityException) {
            }
        }
        update { it.copy(autoSrtFolder = tree?.toString()) }
    }

    /** 끝난(완료·실패·취소) 작업의 동영상 사본과 PCM을 지운다. 다시 시도하면 원본에서 다시 복사한다. */
    fun cleanCopies() {
        viewModelScope.launch {
            val finished = app.store.observeAll().first().filter { it.stage in setOf(Stage.DONE, Stage.FAILED, Stage.CANCELLED) }
            withContext(Dispatchers.IO) { finished.forEach { AndroidPipelineEnv.deleteJobFiles(app, it.id) } }
            finished.forEach { j -> app.store.update(j.id) { it.copy(videoPath = null) } }
            refreshCopies()
            message.value = "끝난 작업 ${finished.size}개의 사본을 정리했어요."
        }
    }

    /** 고른 글꼴 파일을 앱 안에 복사해 자막 글꼴로 쓴다. 글꼴이 아니면 저장하지 않는다. */
    fun importFont(uri: Uri) {
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) {
                val target = SubtitleTypefaces.customFile(app)
                val temp = File(target.parentFile, "incoming-font")
                try {
                    target.parentFile?.mkdirs()
                    app.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
                        ?: return@withContext null
                    if (SubtitleTypefaces.loadCustom(temp) == null) return@withContext null
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                    }
                    displayName(uri) ?: "내 글꼴"
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                } finally {
                    temp.delete()
                }
            }
            if (name == null) {
                message.value = "글꼴 파일을 읽지 못했어요."
                return@launch
            }
            app.settings.update { it.copy(subtitleStyle = it.subtitleStyle.copy(font = SubtitleFont.CUSTOM, customFontName = name)) }
            message.value = "글꼴을 불러왔어요."
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }
}
