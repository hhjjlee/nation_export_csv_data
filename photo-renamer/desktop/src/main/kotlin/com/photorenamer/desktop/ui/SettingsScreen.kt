package com.photorenamer.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.photorenamer.app.learn.TitleRules
import com.photorenamer.app.naming.DateSource
import com.photorenamer.app.naming.DateStyle
import com.photorenamer.app.naming.FileNames
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.CLAUDE_MODELS
import com.photorenamer.app.settings.Engine
import java.time.LocalDate

/**
 * 설정. 바꾼 것은 곧바로 저장된다. 저장된 API 키는 다시 보여 주지 않고 "저장됨"으로만 알린다.
 * [today]는 이름 모양의 예시를 만드는 데 쓴다.
 */
@Composable
fun SettingsScreen(model: SettingsModel, today: LocalDate, onBack: () -> Unit) {
    val settings by model.state.collectAsState()
    val stored by model.storedKeys.collectAsState()
    val geminiModels by model.geminiModels.collectAsState()
    val sendToOn by model.sendToOn.collectAsState()
    val message by model.message.collectAsState()

    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
        ) {
            TextButton(onClick = onBack) { Text("뒤로") }
            Text("설정", style = MaterialTheme.typography.titleLarge)
        }
        HorizontalDivider()
        val scroll = rememberScrollState()
        Box(Modifier.weight(1f)) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 24.dp, end = 28.dp).widthIn(max = 760.dp),
            ) {
                Section("API 키", first = true)
                Note(
                    if (model.keepsKeys) {
                        "쓰는 엔진의 키만 넣으면 돼요. 키는 이 PC의 윈도우 계정으로 암호화되어 저장되고, 해당 서비스로만 보내져요."
                    } else {
                        "쓰는 엔진의 키만 넣으면 돼요. 이 PC에서는 키를 암호화할 수 없어서 파일에 남기지 않아요. 프로그램을 끄면 키를 다시 넣어야 해요."
                    },
                )
                KeyField(
                    ApiKeyType.GEMINI, "Gemini", "aistudio.google.com/apikey 에서 발급 (무료 사용량 있음)",
                    stored = ApiKeyType.GEMINI in stored,
                    onSave = { model.saveKey(ApiKeyType.GEMINI, it) }, onClear = { model.saveKey(ApiKeyType.GEMINI, null) },
                )
                KeyField(
                    ApiKeyType.CLAUDE, "Claude", "platform.claude.com/settings/keys 에서 발급 (유료)",
                    stored = ApiKeyType.CLAUDE in stored,
                    onSave = { model.saveKey(ApiKeyType.CLAUDE, it) }, onClear = { model.saveKey(ApiKeyType.CLAUDE, null) },
                )

                Section("제목 엔진")
                Choice("engine", listOf(Engine.GEMINI to "Gemini (기본)", Engine.CLAUDE to "Claude"), settings.engine, { it.name }) { v ->
                    model.update { it.copy(engine = v) }
                }

                Section("Gemini 모델")
                ModelField(settings.geminiModel, geminiModels.map { it.id }, onLoad = { model.loadGeminiModels() }) { v ->
                    model.update { it.copy(geminiModel = v.trim()) }
                }

                Section("Claude 모델")
                Choice("claudeModel", CLAUDE_MODELS.map { it to claudeLabel(it) }, settings.claudeModel, { it }) { v ->
                    model.update { it.copy(claudeModel = v) }
                }

                Section("이름 모양")
                Choice(
                    "pattern",
                    listOf(
                        NamePattern.TITLE_DATE to "핵심내용_날짜 (기본)",
                        NamePattern.DATE_TITLE to "날짜_핵심내용",
                        NamePattern.TITLE_ONLY to "핵심내용만",
                    ),
                    settings.pattern,
                    { it.name },
                ) { v -> model.update { it.copy(pattern = v) } }
                Note("예: ${FileNames.compose("스타벅스 영수증", today, settings.pattern, settings.dateStyle)}.jpg")

                Section("날짜 형식")
                Choice(
                    "dateStyle",
                    DateStyle.entries.map { style -> style to FileNames.dateText(today, style) + if (style == DateStyle.DASHED) " (기본)" else "" },
                    settings.dateStyle,
                    { it.name },
                ) { v -> model.update { it.copy(dateStyle = v) } }

                Section("날짜 기준")
                Choice(
                    "dateSource",
                    listOf(DateSource.FILE to "촬영·저장 날짜 (기본)", DateSource.CONTENT_FIRST to "사진 속 날짜 우선"),
                    settings.dateSource,
                    { it.name },
                ) { v -> model.update { it.copy(dateSource = v) } }
                Note("'사진 속 날짜 우선'은 영수증·문서에 적힌 날짜를 AI가 읽어 쓰고, 읽지 못하면 촬영·저장 날짜를 써요.")

                Section("추가 지시 (선택)")
                TextSetting(
                    label = "AI에게 덧붙일 말",
                    value = settings.extraInstruction,
                    singleLine = false,
                    validate = { it.length <= MAX_INSTRUCTION },
                    errorText = "${MAX_INSTRUCTION}자까지 쓸 수 있어요.",
                ) { v -> model.update { it.copy(extraInstruction = v.trim()) } }
                Note("예: 영수증은 가게 이름과 금액을 넣어 줘 / 제목은 영어로")

                Section("이름 규칙")
                Note(
                    "AI가 제목을 지을 때 지키는 규칙이에요. 미리보기에서 AI가 지은 이름을 고쳐서 바꾸면, " +
                        "고친 내용에서 규칙을 찾아 저장할지 물어봐요. 여기에 직접 적을 수도 있어요.",
                )
                TitleRulesSetting(settings.titleRules, onAdd = { model.addRule(it) }, onReplace = { old, new -> model.replaceRule(old, new) }, onRemove = { model.removeRule(it) })

                Section("탐색기 '보내기' 메뉴")
                if (model.sendToAvailable) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Switch(checked = sendToOn, onCheckedChange = { model.setSendTo(it) }, modifier = Modifier.testTag("sendTo"))
                        Text(if (sendToOn) "'보내기' 메뉴에 들어 있음" else "'보내기' 메뉴에 넣기")
                    }
                    Note(
                        "켜 두면 탐색기에서 사진을 고르고 마우스 오른쪽 버튼 → '보내기' → '사진 이름 정리'로 넘길 수 있어요. " +
                            "윈도우 11에서는 오른쪽 버튼 메뉴의 '더 많은 옵션 표시' 안에 있어요. 넘겨받은 사진도 미리보기에서 확인을 눌러야만 이름이 바뀝니다.",
                    )
                } else {
                    Note("이 기능은 윈도우에서 실행 파일(PhotoRenamer.exe)로 켰을 때만 쓸 수 있어요.")
                }

                Section("개인정보")
                Note(
                    "고른 사진은 긴 변 1024px로 줄인 사본만, 고른 엔진의 서비스(Google 또는 Anthropic)로 보내요. " +
                        "위치 같은 사진 정보(EXIF)는 보내지 않고, 원본 파일은 제자리에서 이름만 바뀌어요.",
                )
                model.dataDir?.let { Note("설정·이름 규칙·기록은 이 PC의 $it 폴더에 저장돼요. 폰 앱의 것과는 따로예요.") }
                Spacer(Modifier.height(24.dp))
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp))
        }
        message?.let { MessageBar(it, onDismiss = { model.message.value = null }) }
    }
}

private const val MAX_INSTRUCTION = 200

private fun claudeLabel(model: String) = when {
    "opus" in model -> "$model (기본, 가장 정확)"
    "haiku" in model -> "$model (가장 빠르고 저렴)"
    else -> model
}

@Composable
private fun Section(title: String, first: Boolean = false) {
    if (first) Spacer(Modifier.height(6.dp)) else HorizontalDivider(Modifier.padding(top = 8.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** 여럿 중 하나 고르기. 각 줄의 표시는 "[tag]:[tagOf]"이다. */
@Composable
private fun <T> Choice(tag: String, options: List<Pair<T, String>>, selected: T, tagOf: (T) -> String, onSelect: (T) -> Unit) {
    Column {
        options.forEach { (value, label) ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .testTag("$tag:${tagOf(value)}")
                    .selectable(selected = value == selected, onClick = { onSelect(value) }, role = Role.RadioButton)
                    .padding(vertical = 5.dp),
            ) {
                RadioButton(selected = value == selected, onClick = null)
                Text(label, Modifier.padding(start = 8.dp))
            }
        }
    }
}

/** 키를 넣는 칸. 넣는 동안에도 글자는 가려지고, 저장하면 칸을 비운다. */
@Composable
private fun KeyField(type: ApiKeyType, name: String, help: String, stored: Boolean, onSave: (String) -> Unit, onClear: () -> Unit) {
    val state = rememberTextFieldState()
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedSecureTextField(
            state = state,
            label = { Text("$name API 키") },
            placeholder = { Text(if (stored) "저장된 키 있음 (바꾸려면 새 키 입력)" else "키를 붙여 넣으세요") },
            supportingText = { Text(if (stored) "저장됨 · $help" else help) },
            modifier = Modifier.weight(1f).testTag("key:${type.name}"),
        )
        TextButton(
            onClick = {
                onSave(state.text.toString())
                state.clearText()
            },
            enabled = state.text.isNotBlank(),
            modifier = Modifier.padding(top = 8.dp).testTag("saveKey:${type.name}"),
        ) { Text("저장") }
        if (stored) TextButton(onClick = onClear, modifier = Modifier.padding(top = 8.dp).testTag("clearKey:${type.name}")) { Text("지우기") }
    }
}

@Composable
private fun TextSetting(
    label: String,
    value: String,
    singleLine: Boolean = true,
    validate: (String) -> Boolean = { true },
    errorText: String = "",
    onSave: (String) -> Unit,
) {
    var text by remember(value) { mutableStateOf(value) }
    val valid = validate(text)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(label) },
            singleLine = singleLine,
            maxLines = if (singleLine) 1 else 4,
            isError = !valid,
            supportingText = if (!valid) ({ Text(errorText) }) else null,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { onSave(text) }, enabled = valid && text != value) { Text("적용") }
    }
}

@Composable
private fun ModelField(value: String, options: List<String>, onLoad: () -> Unit, onSave: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextSetting("모델 이름", value, validate = { it.isNotBlank() }, errorText = "모델 이름을 입력해 주세요.", onSave = onSave)
    Box {
        TextButton(onClick = { if (options.isEmpty()) onLoad() else open = true }) {
            Text(if (options.isEmpty()) "목록 불러오기" else "목록에서 고르기")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { id ->
                DropdownMenuItem(text = { Text(id) }, onClick = {
                    onSave(id)
                    open = false
                })
            }
        }
    }
}

/** 저장된 이름 규칙 목록. 직접 더하고, 고치고, 지울 수 있다. 고칠 규칙은 목록의 그 자리에서 바로 글자 칸으로 바뀐다. */
@Composable
private fun TitleRulesSetting(rules: List<String>, onAdd: (String) -> Unit, onReplace: (old: String, new: String) -> Unit, onRemove: (String) -> Unit) {
    var editing by remember { mutableStateOf<String?>(null) }
    if (rules.isEmpty()) Note("아직 저장된 규칙이 없어요.")
    Column {
        rules.forEach { rule ->
            if (rule == editing) {
                RuleEditor(
                    rule = rule,
                    others = rules - rule,
                    onSave = { text ->
                        onReplace(rule, text)
                        editing = null
                    },
                    onDelete = {
                        onRemove(rule)
                        editing = null
                    },
                    onCancel = { editing = null },
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(rule, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { editing = rule }, modifier = Modifier.testTag("editRule:$rule")) { Text("고치기") }
                }
            }
        }
    }
    Text("${rules.size} / ${TitleRules.MAX_COUNT}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (rules.size >= TitleRules.MAX_COUNT) {
        Note("규칙은 ${TitleRules.MAX_COUNT}개까지 저장할 수 있어요. 새로 넣으려면 먼저 하나를 지워 주세요.")
    } else {
        NewRuleField(rules, onAdd)
    }
}

/** 규칙으로 쓸 수 없는 글이면 그 이유를, 쓸 수 있으면 null을 준다. [others]는 이미 있는 다른 규칙들이다. */
private fun ruleError(text: String, others: List<String>): String? = when {
    TitleRules.length(TitleRules.clean(text)) > TitleRules.MAX_LENGTH -> "${TitleRules.MAX_LENGTH}자까지 쓸 수 있어요."
    text.isNotBlank() && TitleRules.contains(others, text) -> "이미 있는 규칙이에요."
    else -> null
}

@Composable
private fun NewRuleField(rules: List<String>, onAdd: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val error = ruleError(text, rules)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("새 규칙") },
            placeholder = { Text("예: 영수증은 가게 이름 뒤에 금액을 붙인다") },
            maxLines = 3,
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            modifier = Modifier.weight(1f).testTag("newRule"),
        )
        TextButton(
            onClick = {
                onAdd(text)
                text = ""
            },
            enabled = error == null && TitleRules.isValid(text),
        ) { Text("추가") }
    }
}

/** 목록 안에서 규칙 하나를 고치거나 지우는 칸. */
@Composable
private fun RuleEditor(rule: String, others: List<String>, onSave: (String) -> Unit, onDelete: () -> Unit, onCancel: () -> Unit) {
    var text by remember(rule) { mutableStateOf(rule) }
    val error = ruleError(text, others)
    Column(Modifier.padding(vertical = 4.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("규칙 고치기") },
            maxLines = 4,
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            modifier = Modifier.fillMaxWidth().testTag("ruleEditor"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { onSave(text) }, enabled = error == null && TitleRules.isValid(text)) { Text("규칙 저장") }
            TextButton(onClick = onDelete) { Text("규칙 지우기", color = MaterialTheme.colorScheme.error) }
            TextButton(onClick = onCancel) { Text("취소") }
        }
    }
}
