@file:OptIn(ExperimentalMaterial3Api::class)

package com.subtitlemaker.app.ui.settings

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.subtitlemaker.app.rules.FileNameRule
import com.subtitlemaker.app.rules.RuleLines
import com.subtitlemaker.app.rules.TranslationRules
import com.subtitlemaker.app.rules.TranslationTone

/** 설정 → 규칙: 번역 규칙, 찾아 바꾸기, 파일 이름, 자동 처리. */
@Composable
fun RulesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: SettingsViewModel = viewModel { SettingsViewModel(context.app) }
    val s by vm.settings.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirmAll by remember { mutableStateOf(false) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) vm.setAutoSrtFolder(uri) }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.message.value = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("규칙") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. 번역 규칙
            RuleSection("번역 규칙", "번역할 때 AI에게 함께 알려 줘요. 새로 번역하는 자막부터 적용돼요.")
            Text("말투", style = MaterialTheme.typography.titleSmall)
            listOf(
                TranslationTone.AUTO to "AI가 알아서 (화자 관계를 보고)",
                TranslationTone.POLITE to "항상 존댓말",
                TranslationTone.CASUAL to "항상 반말",
            ).forEach { (tone, label) ->
                Row(
                    Modifier.fillMaxWidth().selectable(s.translationRules.tone == tone, role = Role.RadioButton) {
                        vm.update { it.copy(translationRules = it.translationRules.copy(tone = tone)) }
                    }.padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.translationRules.tone == tone, onClick = null)
                    Text(label, Modifier.padding(start = 8.dp))
                }
            }
            RuleText(
                label = "용어집 (한 줄에 하나: 원문 = 번역)",
                placeholder = "Tony = 토니\nNew York = 뉴욕",
                value = s.translationRules.glossary,
                hint = { t -> "${RuleLines.parse(t).size.coerceAtMost(TranslationRules.MAX_GLOSSARY)}개 · 최대 ${TranslationRules.MAX_GLOSSARY}개" },
            ) { v -> vm.update { it.copy(translationRules = it.translationRules.copy(glossary = v)) } }
            RuleText(
                label = "그 밖의 부탁",
                placeholder = "예: 욕설은 순화해 주세요. 존칭은 '님'으로.",
                value = s.translationRules.note,
                hint = { t -> "${t.trim().length} / ${TranslationRules.MAX_NOTE}자" },
            ) { v -> vm.update { it.copy(translationRules = it.translationRules.copy(note = v)) } }

            // 2. 찾아 바꾸기
            RuleSection(
                "자막 찾아 바꾸기",
                "번역된 자막의 말을 바꿔요(원문은 그대로). 위에서부터 차례로 적용해요. '음 =' 처럼 뒤를 비우면 그 말을 지워요. " +
                    "글자 그대로 찾으니 짧은 말은 다른 낱말 안에서도 바뀔 수 있어요.",
            )
            RuleText(
                label = "규칙 (한 줄에 하나: 찾을 말 = 바꿀 말)",
                placeholder = "헐 = 어머\n음 =",
                value = s.replaceRules,
                hint = { t -> "${RuleLines.parse(t, allowEmptyTarget = true).size}개" },
            ) { v -> vm.update { it.copy(replaceRules = v) } }
            OutlinedButton(
                onClick = { confirmAll = true },
                enabled = RuleLines.parse(s.replaceRules, allowEmptyTarget = true).isNotEmpty(),
            ) { Text("완성된 모든 자막에 지금 적용") }
            Hint("자막 하나에만 적용하려면 편집 화면의 ⋮ → ‘찾아 바꾸기 규칙 적용’을 누르세요.")

            // 3. 파일 이름
            RuleSection("파일 이름", "만드는 파일 이름 앞에 붙는 글자를 바꾸고, 이름 뒤에 날짜를 붙일 수 있어요. 이미 만든 파일 이름은 그대로예요.")
            FileNameEditor(s.fileNames) { r -> vm.update { it.copy(fileNames = r.clean()) } }

            // 4. 자동 처리
            RuleSection("자동 처리", "")
            val folder = s.autoSrtFolder
            Row(
                Modifier.fillMaxWidth().toggleable(value = folder != null, role = Role.Switch) { on ->
                    if (on) pickFolder.launch(null) else vm.setAutoSrtFolder(null)
                }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("자막이 완성되면 SRT 자동 저장")
                    Text(
                        if (folder == null) "켜면 저장할 폴더를 한 번 골라요. 기본 자막 모드로 저장해요."
                        else "저장할 곳: ${folderLabel(folder)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = folder != null, onCheckedChange = null)
            }
            if (folder != null) TextButton(onClick = { pickFolder.launch(Uri.parse(folder)) }) { Text("폴더 바꾸기") }
            Box(Modifier.padding(bottom = 32.dp))
        }
    }

    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text("모든 자막에 적용할까요?") },
            text = { Text("완성된 모든 자막의 번역에서 규칙에 맞는 말을 바꿔요. 이미 만든 SRT·자막 입힌 동영상은 바뀌지 않아요. 되돌리기는 없어요.") },
            confirmButton = { TextButton(onClick = { confirmAll = false; vm.applyReplaceRulesToAll() }) { Text("적용") } },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun RuleSection(title: String, description: String) {
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    if (description.isNotEmpty()) Hint(description)
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** 여러 줄 입력 + 저장 단추. 저장 전에는 바뀐 걸 알 수 있게 단추만 켠다. */
@Composable
private fun RuleText(label: String, placeholder: String, value: String, hint: (String) -> String, onSave: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    Column {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(label) },
            placeholder = { Text(placeholder) },
            minLines = 3,
            maxLines = 10,
            supportingText = { Text(hint(text)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onSave(text) }, enabled = text != value) { Text("저장") }
            if (text != value) TextButton(onClick = { text = value }) { Text("되돌리기") }
        }
    }
}

@Composable
private fun FileNameEditor(rule: FileNameRule, onSave: (FileNameRule) -> Unit) {
    var draft by remember(rule) { mutableStateOf(rule) }
    val fields: List<Triple<String, String, (String) -> FileNameRule>> = listOf(
        Triple("SRT 자막 (기본: 없음)", draft.srt) { v -> draft.copy(srt = v) },
        Triple("자막 입힌 동영상 (기본: SUB_)", draft.sub) { v -> draft.copy(sub = v) },
        Triple("캡처 (기본: CAP_)", draft.capture) { v -> draft.copy(capture = v) },
        Triple("GIF (기본: GIF_)", draft.gif) { v -> draft.copy(gif = v) },
        Triple("편집한 동영상 (기본: EDIT_)", draft.edit) { v -> draft.copy(edit = v) },
        Triple("동영상 편집기로 만든 것 (기본: CUT_)", draft.cut) { v -> draft.copy(cut = v) },
    )
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        fields.forEach { (label, value, set) ->
            OutlinedTextField(
                value = value,
                onValueChange = { draft = set(it.take(FileNameRule.MAX_PREFIX)) },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            Modifier.fillMaxWidth().toggleable(value = draft.addDate, role = Role.Switch) { draft = draft.copy(addDate = it) }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("이름 뒤에 날짜 붙이기 (예: _20261217)", Modifier.weight(1f))
            Switch(checked = draft.addDate, onCheckedChange = null)
        }
        Hint("예: ${draft.example()}")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(draft) }, enabled = draft.clean() != rule.clean()) { Text("저장") }
            TextButton(onClick = { draft = FileNameRule() }, enabled = draft != FileNameRule()) { Text("기본값으로") }
        }
    }
}

/** 트리 URI에서 사람이 읽을 폴더 이름: "primary:Download/Subs" → "내장 저장소/Download/Subs". */
private fun folderLabel(tree: String): String = runCatching {
    val id = DocumentsContract.getTreeDocumentId(Uri.parse(tree))
    val (volume, path) = if (':' in id) id.substringBefore(':') to id.substringAfter(':') else "" to id
    val root = if (volume == "primary") "내장 저장소" else volume
    if (path.isEmpty()) root else "$root/$path"
}.getOrDefault("고른 폴더")
