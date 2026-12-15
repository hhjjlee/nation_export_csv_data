@file:OptIn(ExperimentalMaterial3Api::class)

package com.photorenamer.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.photorenamer.app.app
import com.photorenamer.app.learn.TitleRules
import com.photorenamer.app.naming.DateSource
import com.photorenamer.app.naming.DateStyle
import com.photorenamer.app.naming.FileNames
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.AppSettings
import com.photorenamer.app.settings.CLAUDE_MODELS
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.ui.ConsentSkip
import com.photorenamer.app.ui.gallery.openAppSettings
import com.photorenamer.app.ui.gallery.photoPermissions
import com.photorenamer.app.ui.openManageMediaSettings
import com.photorenamer.app.ui.readConsentSkip
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = LocalContext.current.app
    val vm: SettingsViewModel = viewModel { SettingsViewModel(app.settings) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val stored by vm.storedKeys.collectAsStateWithLifecycle()
    val models by vm.geminiModels.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.message.value = null
        }
    }

    // 시스템 설정 화면이나 권한 창에서 돌아올 때마다 허용 창 상태를 다시 읽는다.
    val context = LocalContext.current
    var consentSkip by remember { mutableStateOf(readConsentSkip(context)) }
    LifecycleResumeEffect(Unit) {
        consentSkip = readConsentSkip(context)
        onPauseOrDispose { }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        consentSkip = readConsentSkip(context)
        // 시스템이 더는 권한 창을 띄우지 않으면(여러 번 거부한 뒤) 앱 설정 화면에서 직접 허용해야 한다.
        if (consentSkip == ConsentSkip.NEEDS_PERMISSION) openAppSettings(context)
    }

    SettingsContent(
        settings = settings,
        storedKeys = stored,
        geminiModels = models.map { it.id },
        snackbar = snackbar,
        onBack = onBack,
        onUpdate = vm::update,
        onSaveKey = vm::saveKey,
        onLoadGeminiModels = vm::loadGeminiModels,
        consentSkip = consentSkip,
        onOpenConsentSettings = { openManageMediaSettings(context) },
        onGrantConsentPermissions = { permissionLauncher.launch(photoPermissions()) },
    )
}

@Composable
fun SettingsContent(
    settings: AppSettings,
    storedKeys: Set<ApiKeyType>,
    geminiModels: List<String>,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onSaveKey: (ApiKeyType, String?) -> Unit,
    onLoadGeminiModels: () -> Unit,
    consentSkip: ConsentSkip,
    onOpenConsentSettings: () -> Unit,
    onGrantConsentPermissions: () -> Unit,
    today: LocalDate = LocalDate.now(),
) {
    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text("설정") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("API 키")
            Note("쓰는 엔진의 키만 넣으면 돼요. 키는 이 폰 안에서 암호화되어 저장되고, 해당 서비스로만 보내져요.")
            KeyField(
                "Gemini", "aistudio.google.com/apikey 에서 발급 (무료 사용량 있음)",
                stored = ApiKeyType.GEMINI in storedKeys,
                onSave = { onSaveKey(ApiKeyType.GEMINI, it) }, onClear = { onSaveKey(ApiKeyType.GEMINI, null) },
            )
            KeyField(
                "Claude", "platform.claude.com/settings/keys 에서 발급 (유료)",
                stored = ApiKeyType.CLAUDE in storedKeys,
                onSave = { onSaveKey(ApiKeyType.CLAUDE, it) }, onClear = { onSaveKey(ApiKeyType.CLAUDE, null) },
            )

            Section("제목 엔진")
            Choice(listOf(Engine.GEMINI to "Gemini (기본)", Engine.CLAUDE to "Claude"), settings.engine) { v ->
                onUpdate { it.copy(engine = v) }
            }

            Section("Gemini 모델")
            ModelField("모델 이름", settings.geminiModel, geminiModels, onLoadGeminiModels) { v ->
                onUpdate { it.copy(geminiModel = v.trim()) }
            }

            Section("Claude 모델")
            Choice(
                CLAUDE_MODELS.map { it to claudeLabel(it) },
                settings.claudeModel,
            ) { v -> onUpdate { it.copy(claudeModel = v) } }

            Section("이름 모양")
            Choice(
                listOf(
                    NamePattern.TITLE_DATE to "핵심내용_날짜 (기본)",
                    NamePattern.DATE_TITLE to "날짜_핵심내용",
                    NamePattern.TITLE_ONLY to "핵심내용만",
                ),
                settings.pattern,
            ) { v -> onUpdate { it.copy(pattern = v) } }
            Note("예: ${FileNames.compose("스타벅스 영수증", today, settings.pattern, settings.dateStyle)}.jpg")

            Section("날짜 형식")
            Choice(
                DateStyle.entries.map { style ->
                    style to today.format(DateTimeFormatter.ofPattern(style.pattern)) + if (style == DateStyle.DASHED) " (기본)" else ""
                },
                settings.dateStyle,
            ) { v -> onUpdate { it.copy(dateStyle = v) } }

            Section("날짜 기준")
            Choice(
                listOf(
                    DateSource.FILE to "촬영·저장 날짜 (기본)",
                    DateSource.CONTENT_FIRST to "사진 속 날짜 우선",
                ),
                settings.dateSource,
            ) { v -> onUpdate { it.copy(dateSource = v) } }
            Note("'사진 속 날짜 우선'은 영수증·문서에 적힌 날짜를 AI가 읽어 쓰고, 읽지 못하면 촬영·저장 날짜를 써요.")

            Section("추가 지시 (선택)")
            TextSetting(
                label = "AI에게 덧붙일 말",
                value = settings.extraInstruction,
                singleLine = false,
                validate = { it.length <= MAX_INSTRUCTION },
                errorText = "${MAX_INSTRUCTION}자까지 쓸 수 있어요.",
            ) { v -> onUpdate { it.copy(extraInstruction = v.trim()) } }
            Note("예: 영수증은 가게 이름과 금액을 넣어 줘 / 제목은 영어로")

            Section("이름 규칙")
            Note(
                "AI가 제목을 지을 때 지키는 규칙이에요. 미리보기에서 AI가 지은 이름을 고쳐서 바꾸면, " +
                    "고친 내용에서 규칙을 찾아 저장할지 물어봐요. 여기에 직접 적을 수도 있어요.",
            )
            TitleRulesSetting(settings.titleRules) { change -> onUpdate { it.copy(titleRules = change(it.titleRules)) } }

            Section("이름 바꿀 때 허용 창")
            ConsentSkipSetting(consentSkip, onOpenConsentSettings, onGrantConsentPermissions)

            Section("개인정보")
            Note(
                "고른 사진은 긴 변 1024px로 줄인 사본만, 고른 엔진의 서비스(Google 또는 Anthropic)로 보내요. " +
                    "위치 같은 사진 정보(EXIF)는 보내지 않고, 원본 파일은 이름만 바뀌어요.",
            )
            Box(Modifier.padding(bottom = 32.dp))
        }
    }
}

private const val MAX_INSTRUCTION = 200

/** 안드로이드가 이름을 바꿀 때마다 띄우는 "수정 허용" 창을 건너뛸지. 켜고 끄는 일은 시스템 화면에서 한다. */
@Composable
private fun ConsentSkipSetting(state: ConsentSkip, onOpenSystemSettings: () -> Unit, onGrantPermissions: () -> Unit) {
    val status = when (state) {
        ConsentSkip.UNSUPPORTED -> "이 폰에서는 지원하지 않음"
        ConsentSkip.OFF -> "매번 물어봄"
        ConsentSkip.NEEDS_PERMISSION -> "권한이 더 필요함"
        ConsentSkip.ON -> "묻지 않고 바꿈"
    }
    Text("지금: $status", style = MaterialTheme.typography.bodyLarge)
    when (state) {
        ConsentSkip.UNSUPPORTED ->
            Note("안드로이드 12 이상에서만 허용 창을 건너뛸 수 있어요. 이 폰에서는 이름을 바꿀 때마다 허용 창이 떠요.")
        ConsentSkip.OFF, ConsentSkip.ON -> {
            Note(
                "시스템 설정에서 '미디어 관리 허용'을 켜면 이름을 바꾸거나 되돌릴 때 안드로이드의 '수정 허용' 창이 뜨지 않아요. " +
                    "이름은 여전히 미리보기에서 확인을 눌러야만 바뀝니다. 같은 화면에서 다시 끌 수 있어요.",
            )
            TextButton(onClick = onOpenSystemSettings) { Text("시스템 설정 열기") }
        }
        ConsentSkip.NEEDS_PERMISSION -> {
            Note(
                "'미디어 관리 허용'은 켜져 있지만, 사진 전체 접근과 사진의 위치 정보 접근 권한이 있어야 허용 창이 생략돼요. " +
                    "('선택한 사진만 허용' 상태에서는 생략되지 않아요.) 앱은 사진의 위치 정보를 읽거나 쓰지 않습니다.",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onGrantPermissions) { Text("권한 허용") }
                TextButton(onClick = onOpenSystemSettings) { Text("시스템 설정 열기") }
            }
        }
    }
}

/**
 * 저장된 이름 규칙 목록. 직접 더하고, 고치고, 지울 수 있다. [onChange]는 지금 저장된 목록을 받아 새 목록을 돌려준다.
 * 고칠 규칙은 목록의 그 자리에서 바로 글자 칸으로 바뀐다.
 */
@Composable
private fun TitleRulesSetting(rules: List<String>, onChange: ((List<String>) -> List<String>) -> Unit) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    if (rules.isEmpty()) Note("아직 저장된 규칙이 없어요.")
    Column {
        rules.forEach { rule ->
            if (rule == editing) {
                // 고치는 동안 목록이 달라졌을 수 있으니, 저장할 때 그 규칙의 자리를 다시 찾는다.
                RuleEditor(
                    rule = rule,
                    others = rules - rule,
                    onSave = { text ->
                        onChange { current -> current.indexOf(rule).let { i -> if (i < 0) current else TitleRules.replace(current, i, text) } }
                        editing = null
                    },
                    onDelete = {
                        onChange { current -> TitleRules.remove(current, current.indexOf(rule)) }
                        editing = null
                    },
                    onCancel = { editing = null },
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(rule, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    IconButton(onClick = { editing = rule }) { Icon(Icons.Default.Edit, contentDescription = "규칙 고치기: $rule") }
                }
            }
        }
    }
    Text(
        "${rules.size} / ${TitleRules.MAX_COUNT}",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (rules.size >= TitleRules.MAX_COUNT) {
        Note("규칙은 ${TitleRules.MAX_COUNT}개까지 저장할 수 있어요. 새로 넣으려면 먼저 하나를 지워 주세요.")
    } else {
        NewRuleField(rules) { text -> onChange { TitleRules.add(it, listOf(text)) } }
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
    var text by rememberSaveable { mutableStateOf("") }
    val error = ruleError(text, rules)
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("새 규칙") },
            placeholder = { Text("예: 영수증은 가게 이름 뒤에 금액을 붙인다") },
            maxLines = 3,
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            modifier = Modifier.weight(1f),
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
    var text by rememberSaveable(rule) { mutableStateOf(rule) }
    val error = ruleError(text, others)
    Column(Modifier.padding(vertical = 4.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("규칙 고치기") },
            maxLines = 4,
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { onSave(text) }, enabled = error == null && TitleRules.isValid(text)) { Text("규칙 저장") }
            TextButton(onClick = onDelete) { Text("규칙 지우기", color = MaterialTheme.colorScheme.error) }
            TextButton(onClick = onCancel) { Text("취소") }
        }
    }
}

private fun claudeLabel(model: String) = when {
    "opus" in model -> "$model (기본, 가장 정확)"
    "haiku" in model -> "$model (가장 빠르고 저렴)"
    else -> model
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun <T> Choice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Column {
        options.forEach { (value, label) ->
            Row(
                Modifier.fillMaxWidth().selectable(selected = value == selected, onClick = { onSelect(value) }, role = Role.RadioButton)
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = value == selected, onClick = null)
                Text(label, Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun KeyField(name: String, help: String, stored: Boolean, onSave: (String) -> Unit, onClear: () -> Unit) {
    val state = rememberTextFieldState()
    Column {
        OutlinedSecureTextField(
            state = state,
            label = { Text("$name API 키") },
            placeholder = { Text(if (stored) "저장된 키 있음 (바꾸려면 새 키 입력)" else "키를 붙여 넣으세요") },
            supportingText = { Text(if (stored) "저장됨 · $help" else help) },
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
    singleLine: Boolean = true,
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
