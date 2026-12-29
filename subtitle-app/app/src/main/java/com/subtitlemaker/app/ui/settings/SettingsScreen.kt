@file:OptIn(ExperimentalMaterial3Api::class)

package com.subtitlemaker.app.ui.settings

import com.subtitlemaker.app.pipeline.JobQueue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.subtitlemaker.app.app
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.pipeline.displayName
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.CLAUDE_MODELS
import com.subtitlemaker.app.settings.ThemeMode
import com.subtitlemaker.app.transcribe.LanguageCodes
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.transcribe.WhisperModel
import com.subtitlemaker.app.translate.TranslatorId

@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenSubtitleStyle: () -> Unit = {}, onOpenRules: () -> Unit = {}, onOpenUsage: () -> Unit = {}) {
    val context = LocalContext.current
    val vm: SettingsViewModel = viewModel { SettingsViewModel(context.app) }
    val s by vm.settings.collectAsStateWithLifecycle()
    val stored by vm.storedKeys.collectAsStateWithLifecycle()
    val models by vm.geminiModels.collectAsStateWithLifecycle()
    val downloaded by vm.downloaded.collectAsStateWithLifecycle()
    val download by vm.download.collectAsStateWithLifecycle()
    val copies by vm.copiesBytes.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.message.value = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("설정") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("API 키")
            Text(
                "키는 이 폰 안에서 암호화되어 저장되고, 해당 서비스로만 보내져요.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ApiKeyType.entries.forEach { t ->
                KeyField(t.displayName(), stored = t in stored, onSave = { vm.saveKey(t, it) }, onClear = { vm.saveKey(t, null) })
            }

            Section("받아쓰기 엔진")
            Choice(
                listOf(
                    TranscriberId.GEMINI to "Gemini (추천)",
                    TranscriberId.GROQ to "Groq Whisper (빠름)",
                    TranscriberId.LOCAL to "폰 내 whisper (오프라인, 느림)",
                ),
                s.transcriber,
            ) { v -> vm.update { it.copy(transcriber = v) } }

            Section("번역 엔진")
            Choice(listOf(TranslatorId.GEMINI to "Gemini (추천)", TranslatorId.CLAUDE to "Claude"), s.translator) { v ->
                vm.update { it.copy(translator = v) }
            }

            Section("Gemini 모델")
            ModelField("받아쓰기 모델", s.geminiTranscribeModel, models.map { it.id }, vm::loadGeminiModels) { v ->
                vm.update { it.copy(geminiTranscribeModel = v) }
            }
            ModelField("번역 모델", s.geminiTranslateModel, models.map { it.id }, vm::loadGeminiModels) { v ->
                vm.update { it.copy(geminiTranslateModel = v) }
            }

            Section("Claude 모델")
            Choice(CLAUDE_MODELS.map { it to it }, s.claudeModel) { v -> vm.update { it.copy(claudeModel = v) } }

            Section("폰 내 받아쓰기 모델")
            WhisperModel.entries.forEach { m ->
                LocalModelRow(
                    m,
                    selected = s.localModel == m,
                    isDownloaded = m in downloaded,
                    progress = download?.takeIf { it.first == m }?.second,
                    busy = download != null,
                    onSelect = { vm.update { it.copy(localModel = m) } },
                    onDownload = { vm.downloadModel(m) },
                    onCancel = vm::cancelDownload,
                    onDelete = { vm.deleteModel(m) },
                )
            }

            Section("원본 언어")
            TextSetting(
                label = "언어 코드 (비우면 자동 감지, 예: en, ja, zh)",
                value = s.sourceLanguage.orEmpty(),
                validate = { it.isBlank() || LanguageCodes.normalize(it) != null },
                errorText = "알 수 없는 언어 코드예요.",
            ) { v -> vm.update { it.copy(sourceLanguage = LanguageCodes.normalize(v)) } }

            Section("동시에 만들 자막 수")
            Text(
                if (s.transcriber == TranscriberId.LOCAL) "폰 안에서 받아쓰기는 휴대폰에 부담이 커서 늘 하나씩 만들어요."
                else "여러 동영상을 맡기면 이만큼 함께 만들어요. 무료 키는 요청 수 제한이 있어 많이 돌리면 오히려 느려질 수 있어요.",
                style = MaterialTheme.typography.bodySmall,
            )
            Choice(
                (1..JobQueue.MAX_PARALLEL).map { it to if (it == 1) "1개 (하나씩 차례로)" else "${it}개" },
                s.parallelJobs.coerceIn(1, JobQueue.MAX_PARALLEL),
            ) { v -> vm.update { it.copy(parallelJobs = v) } }

            Section("기본 자막 모드")
            Choice(
                listOf(SubtitleMode.KOREAN to "한국어", SubtitleMode.DUAL to "이중 (원문 + 한국어)", SubtitleMode.SOURCE to "원문"),
                s.defaultMode,
            ) { v -> vm.update { it.copy(defaultMode = v) } }

            Section("자막 모양")
            Text(
                "크기 ${s.subtitleStyle.sizePercent}% · 위치 ${positionLabel(s.subtitleStyle.verticalPercent)} · ${fontLabel(s.subtitleStyle)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(onClick = onOpenSubtitleStyle) { Text("자막 크기·위치·글꼴 바꾸기") }

            Section("규칙")
            Text(rulesSummary(s), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onOpenRules) { Text("번역·찾아 바꾸기·파일 이름·자동 저장 규칙") }

            Section("사용량·금액")
            Text("Gemini·Groq·Claude를 쓸 때마다 앱이 직접 센 사용량과 예상 금액(오늘·이번 달·전체, 모델별, 한도 알림)", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onOpenUsage) { Text("API 사용량·금액 보기") }

            Section("자막 입힌 동영상")
            SwitchSetting(
                title = "자막이 완성되면 자동으로 만들기",
                description = "위의 기본 자막 모드로 만들어 갤러리의 Movies/SubtitleApp 폴더에 저장해요. 긴 영상은 오래 걸리고 저장 공간도 많이 써요. " +
                    "켠 뒤에 완성되는 자막부터 만들어요.",
                checked = s.autoBurnIn,
            ) { v -> vm.update { it.copy(autoBurnIn = v) } }
            SwitchSetting(
                title = "자막 입힌 동영상이 만들어지면 원본 지우기",
                description = "안드로이드가 삭제 확인 창을 한 번 띄워요(앱을 열 때). 앱 안 사본이 있으면 편집은 계속할 수 있어요.",
                checked = s.deleteOriginalAfterBurn,
            ) { v -> vm.update { it.copy(deleteOriginalAfterBurn = v) } }

            Section("화면 모드")
            Choice(
                listOf(ThemeMode.SYSTEM to "폰 설정 따르기", ThemeMode.LIGHT to "라이트 모드 (밝게)", ThemeMode.DARK to "다크 모드 (어둡게)"),
                s.theme,
            ) { v -> vm.update { it.copy(theme = v) } }

            Section("고급 (Groq 호환 서버)")
            TextSetting("서버 주소", s.groqBaseUrl, validate = { it.startsWith("https://") }, errorText = "https://로 시작해야 해요.") { v ->
                vm.update { it.copy(groqBaseUrl = v.trim()) }
            }
            TextSetting("모델 이름", s.groqModel, validate = { it.isNotBlank() }, errorText = "모델 이름을 입력해 주세요.") { v ->
                vm.update { it.copy(groqModel = v.trim()) }
            }

            Section("저장 공간")
            Text("동영상 사본·오디오: ${copies / 1_000_000} MB", style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = vm::cleanCopies) { Text("끝난 작업의 사본 정리") }
            Text(
                "정리한 작업도 자막은 남아요. 편집기에서 영상을 다시 보려면 원본이 폰에 있어야 해요.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Box(Modifier.padding(bottom = 32.dp))
        }
    }
}

/** 지금 켜 둔 규칙을 한 줄로. */
private fun rulesSummary(s: com.subtitlemaker.app.settings.AppSettings): String {
    val on = buildList {
        if (!s.translationRules.isEmpty) add("번역")
        if (com.subtitlemaker.app.rules.RuleLines.parse(s.replaceRules, allowEmptyTarget = true).isNotEmpty()) add("찾아 바꾸기")
        if (s.fileNames.clean() != com.subtitlemaker.app.rules.FileNameRule()) add("파일 이름")
        if (s.autoSrtFolder != null) add("SRT 자동 저장")
    }
    return if (on.isEmpty()) "아직 정한 규칙이 없어요." else "켜 둔 규칙: " + on.joinToString(" · ")
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun <T> Choice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Column {
        options.forEach { (value, label) ->
            Row(
                Modifier.fillMaxWidth().selectable(selected = value == selected, onClick = { onSelect(value) }, role = Role.RadioButton)
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = value == selected, onClick = null)
                Text(label, Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun SwitchSetting(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, onValueChange = onChange, role = Role.Switch).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun KeyField(name: String, stored: Boolean, onSave: (String) -> Unit, onClear: () -> Unit) {
    val state = rememberTextFieldState()
    Column {
        OutlinedSecureTextField(
            state = state,
            label = { Text("$name API 키") },
            placeholder = { Text(if (stored) "저장된 키 있음 (바꾸려면 새 키 입력)" else "키를 붙여 넣으세요") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onSave(state.text.toString()); state.clearText() }, enabled = state.text.isNotBlank()) { Text("저장") }
            if (stored) TextButton(onClick = onClear) { Text("지우기") }
        }
    }
}

@Composable
private fun TextSetting(
    label: String,
    value: String,
    validate: (String) -> Boolean = { true },
    errorText: String = "",
    onSave: (String) -> Unit,
) {
    var text by remember(value) { mutableStateOf(value) }
    val valid = validate(text)
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(label) },
            singleLine = true,
            isError = !valid,
            supportingText = if (!valid) ({ Text(errorText) }) else null,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { onSave(text) }, enabled = valid && text != value) { Text("적용") }
    }
}

@Composable
private fun ModelField(label: String, value: String, options: List<String>, onLoad: () -> Unit, onSave: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextSetting(label, value, validate = { it.isNotBlank() }, errorText = "모델 이름을 입력해 주세요.", onSave = onSave)
    Box {
        TextButton(onClick = { if (options.isEmpty()) onLoad() else open = true }) {
            Text(if (options.isEmpty()) "목록 불러오기" else "목록에서 고르기")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { id ->
                DropdownMenuItem(text = { Text(id) }, onClick = { onSave(id); open = false })
            }
        }
    }
}

@Composable
private fun LocalModelRow(
    m: WhisperModel,
    selected: Boolean,
    isDownloaded: Boolean,
    progress: Float?,
    busy: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onSelect)
            Column(Modifier.weight(1f)) {
                Text("${m.name.lowercase()} (약 ${m.approxBytes / 1_000_000} MB)")
                Text(
                    if (isDownloaded) "내려받음" else "아직 없음",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                progress != null -> TextButton(onClick = onCancel) { Text("중지") }
                isDownloaded -> TextButton(onClick = onDelete) { Text("삭제") }
                else -> Button(onClick = onDownload, enabled = !busy) { Text("내려받기") }
            }
        }
        if (progress != null) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Text("내려받는 동안 이 화면을 열어 두세요.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
