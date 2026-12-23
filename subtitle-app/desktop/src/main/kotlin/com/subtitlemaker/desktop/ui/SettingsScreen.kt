package com.subtitlemaker.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.CLAUDE_MODELS
import com.subtitlemaker.app.settings.ThemeMode
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.translate.TranslatorId
import com.subtitlemaker.app.ui.SUBTITLE_MODES
import com.subtitlemaker.desktop.AppContainer
import com.subtitlemaker.desktop.ffmpeg.Ffmpeg
import java.io.File
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(app: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val s by app.settings.settings.collectAsState()
    val prefs by app.settings.desktop.collectAsState()
    fun update(f: (com.subtitlemaker.app.settings.AppSettings) -> com.subtitlemaker.app.settings.AppSettings) {
        scope.launch { app.settings.update(f) }
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("설정") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로") } },
        )
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Section("받아쓰기 (말소리 → 글자)") {
                    Choice("Gemini (구글)", s.transcriber == TranscriberId.GEMINI) { update { it.copy(transcriber = TranscriberId.GEMINI) } }
                    Choice("Groq (빠름, 무료 사용량 있음)", s.transcriber == TranscriberId.GROQ) { update { it.copy(transcriber = TranscriberId.GROQ) } }
                    Text("PC에서 직접 받아쓰기(인터넷 없이)는 다음 버전에서 지원할 예정이에요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (s.transcriber == TranscriberId.GEMINI) {
                        TextSetting("Gemini 모델", s.geminiTranscribeModel) { v -> update { it.copy(geminiTranscribeModel = v) } }
                    } else {
                        TextSetting("Groq 주소", s.groqBaseUrl) { v -> update { it.copy(groqBaseUrl = v) } }
                        TextSetting("Groq 모델", s.groqModel) { v -> update { it.copy(groqModel = v) } }
                    }
                    TextSetting("원래 언어 코드 (비우면 자동 감지, 예: en, ja, zh)", s.sourceLanguage.orEmpty()) { v ->
                        update { it.copy(sourceLanguage = v.trim().lowercase().ifBlank { null }) }
                    }
                }
                Section("번역 (→ 한국어)") {
                    Choice("Gemini (구글)", s.translator == TranslatorId.GEMINI) { update { it.copy(translator = TranslatorId.GEMINI) } }
                    Choice("Claude", s.translator == TranslatorId.CLAUDE) { update { it.copy(translator = TranslatorId.CLAUDE) } }
                    if (s.translator == TranslatorId.GEMINI) {
                        TextSetting("Gemini 모델", s.geminiTranslateModel) { v -> update { it.copy(geminiTranslateModel = v) } }
                    } else {
                        var open by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { open = true }) { Text("Claude 모델: ${s.claudeModel}") }
                            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                                CLAUDE_MODELS.forEach { m ->
                                    DropdownMenuItem(text = { Text(m) }, onClick = { open = false; update { it.copy(claudeModel = m) } })
                                }
                            }
                        }
                    }
                }
                Section("API 키") {
                    Text("키는 이 PC에만 암호화해서 저장해요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    KeyField(app, ApiKeyType.GEMINI, "Gemini API 키")
                    KeyField(app, ApiKeyType.GROQ, "Groq API 키")
                    KeyField(app, ApiKeyType.CLAUDE, "Claude API 키")
                }
                Section("자막 저장") {
                    Text("기본 자막 종류", fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SUBTITLE_MODES.forEach { (m, label) ->
                            FilterChip(selected = s.defaultMode == m, onClick = { update { it.copy(defaultMode = m) } }, label = { Text(label) })
                        }
                    }
                    Toggle("완성되면 SRT 자막 파일 자동 저장", prefs.autoSaveSrt) { v -> scope.launch { app.settings.updateDesktop { it.copy(autoSaveSrt = v) } } }
                    Toggle("완성되면 자막 입힌 동영상도 자동으로 만들기", s.autoBurnIn) { v -> update { it.copy(autoBurnIn = v) } }
                    Text("저장할 곳", fontWeight = FontWeight.Medium)
                    val dir = prefs.outputDir
                    Text(dir ?: "원본 동영상과 같은 폴더 (쓸 수 없으면 문서\\자막 만들기)", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            pickFolder(dir)?.let { f -> scope.launch { app.settings.updateDesktop { it.copy(outputDir = f.path) } } }
                        }) { Text("폴더 고르기") }
                        if (dir != null) {
                            TextButton(onClick = { scope.launch { app.settings.updateDesktop { it.copy(outputDir = null) } } }) { Text("원본 옆에 저장") }
                        }
                    }
                }
                Section("화면") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(ThemeMode.SYSTEM to "윈도우 설정 따르기", ThemeMode.LIGHT to "밝게", ThemeMode.DARK to "어둡게").forEach { (t, label) ->
                            FilterChip(selected = s.theme == t, onClick = { update { it.copy(theme = t) } }, label = { Text(label) })
                        }
                    }
                }
                Section("동영상 처리 프로그램 (ffmpeg)") {
                    val tools = remember { app.tools() }
                    Text(
                        if (tools != null) "찾았어요: ${tools.ffmpeg.parent}" else Ffmpeg.missingText(),
                        color = if (tools != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, onClick = onSelect), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onSelect)
        Text(label)
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** 입력하는 동안은 화면에만 두고, 포커스를 옮기거나 [저장]을 누를 때 저장한다. */
@Composable
private fun TextSetting(label: String, value: String, onSave: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = true, modifier = Modifier.weight(1f))
        if (text != value) TextButton(onClick = { onSave(text) }) { Text("저장") }
    }
}

@Composable
private fun KeyField(app: AppContainer, type: ApiKeyType, label: String) {
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf(app.settings.hasKey(type)) }
    var text by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            text,
            { text = it },
            label = { Text(if (saved) "$label (저장됨)" else label) },
            placeholder = { if (saved) Text("바꾸려면 새 키를 넣으세요") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.weight(1f),
        )
        TextButton(enabled = text.isNotBlank(), onClick = {
            val key = text
            scope.launch {
                try {
                    app.settings.setApiKey(type, key)
                    text = ""
                    saved = app.settings.hasKey(type)
                    app.messages.tryEmit(if (saved) "${label}를 저장했어요." else "${label}를 저장했지만 다시 읽지 못했어요.")
                } catch (e: Exception) {
                    app.messages.tryEmit("${label}를 저장하지 못했어요(${e.message ?: e.javaClass.simpleName}).")
                }
            }
        }) { Text("저장") }
        if (saved) {
            TextButton(onClick = {
                scope.launch {
                    app.settings.setApiKey(type, null)
                    saved = false
                    app.messages.tryEmit("${label}를 지웠어요.")
                }
            }) { Text("지우기") }
        }
    }
}
