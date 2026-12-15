@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.photorenamer.app.ui.preview

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.photorenamer.app.app
import com.photorenamer.app.model.TokenUsage
import com.photorenamer.app.naming.FileNames
import com.photorenamer.app.rename.ItemStatus
import com.photorenamer.app.rename.OutcomeText
import com.photorenamer.app.rename.PreviewText
import com.photorenamer.app.rename.PreviewState
import com.photorenamer.app.rename.ProposalItem
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.app.ui.ConsentSkip
import com.photorenamer.app.ui.Thumbnail
import com.photorenamer.app.ui.WriteConsentEffect
import com.photorenamer.app.ui.gallery.PhotoAccess
import com.photorenamer.app.ui.gallery.photoAccess
import com.photorenamer.app.ui.openManageMediaSettings
import com.photorenamer.app.ui.readConsentSkip
import java.util.Locale
import kotlinx.coroutines.flow.first

@Composable
fun PreviewScreen(onBack: () -> Unit, onDone: () -> Unit, onOpenSettings: () -> Unit) {
    val app = LocalContext.current.app
    val session = remember { app.previewSession }
    if (session == null) {
        // 앱이 다시 만들어져 고른 사진을 잃었다. 이름은 아직 바뀌지 않았으니 갤러리로 돌아가면 된다.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val vm: PreviewViewModel = viewModel {
        PreviewViewModel(
            session.photos, app.namer, app.images, app.media, app.history, session.rules, session.extraInstruction,
            workScope = app.scope, notice = session.notice,
            titleRules = session.titleRules, learner = app.ruleLearner, ruleStore = app.settings,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val phase by vm.phase.collectAsStateWithLifecycle()
    val consent by vm.consent.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val learning by vm.learning.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.message.value = null
        }
    }
    WriteConsentEffect(consent, onShown = vm::onConsentShown, onResult = vm::onConsentResult)
    // 허용 창을 거쳐 이름을 바꿨고, 그 창을 건너뛸 수 있는 폰인데 아직 켜지 않았으면 결과 창에서 한 번만 알려 준다.
    val context = LocalContext.current
    var consentHint by remember { mutableStateOf(false) }
    val done = phase as? Phase.Done
    LaunchedEffect(done) {
        if (done == null || done.outcomes.none { it is RenameOutcome.Renamed }) return@LaunchedEffect
        if (readConsentSkip(context) == ConsentSkip.OFF && !app.settings.settings.first().consentHintSeen) {
            consentHint = true
            app.settings.update { it.copy(consentHintSeen = true) }
        }
    }
    // 이름을 바꾸는 중에는 나갈 수 없고, 끝난 뒤의 뒤로가기는 [확인]과 같다.
    BackHandler(enabled = phase != Phase.Editing) {
        if (phase is Phase.Done) onDone()
    }

    PreviewContent(
        state = state,
        phase = phase,
        snackbar = snackbar,
        onBack = { if (phase == Phase.Editing) onBack() },
        onEdit = vm::edit,
        onInclude = vm::setIncluded,
        onRetry = vm::retry,
        onRetryFailed = vm::retryFailed,
        onRename = vm::requestRename,
        onOpenSettings = onOpenSettings,
        onDone = onDone,
        consentHint = consentHint,
        onOpenConsentSettings = { openManageMediaSettings(context) },
        fullAccess = remember { photoAccess(context) } == PhotoAccess.FULL,
        learning = learning,
        onToggleRule = vm::toggleRule,
        onSaveRules = vm::saveRules,
        onDismissRules = vm::dismissRules,
    )
}

@Composable
fun PreviewContent(
    state: PreviewState,
    phase: Phase,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onEdit: (uri: String, text: String) -> Unit,
    onInclude: (uri: String, included: Boolean) -> Unit,
    onRetry: (uri: String) -> Unit,
    onRetryFailed: () -> Unit,
    onRename: () -> Unit,
    onOpenSettings: () -> Unit,
    onDone: () -> Unit,
    /** 결과 창에 "허용 창을 없앨 수 있다"는 안내를 보여 줄지. */
    consentHint: Boolean = false,
    onOpenConsentSettings: () -> Unit = {},
    /** 갤러리의 모든 사진을 볼 수 있는지. 아니면 넘겨받은 사진의 원본을 못 찾았을 수 있다고 알려 준다. */
    fullAccess: Boolean = true,
    /** 결과 창 아래쪽에 보여 줄 이름 규칙 제안. 체크를 누르면 [onToggleRule], [선택한 규칙 저장]을 누르면 [onSaveRules]. */
    learning: Learning = Learning.None,
    onToggleRule: (String) -> Unit = {},
    onSaveRules: () -> Unit = {},
    onDismissRules: () -> Unit = {},
) {
    val typing = WindowInsets.isImeVisible
    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text("새 이름 미리보기") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") }
                },
            )
        },
        // 글자를 치는 동안에는 목록을 넓게 쓰도록 아래 막대를 숨긴다.
        bottomBar = { if (!typing) RenameBar(state, phase, onRename) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ProgressHeader(state, onRetryFailed)
            if (state.authFailed) AuthBanner(onOpenSettings, onRetryFailed)
            PreviewText.copyNotice(state.copyItems, fullAccess)?.let { CopyNotice(it) }
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxSize()) {
                items(state.items, key = { it.photo.uri }) { item ->
                    ProposalRow(
                        item = item,
                        finalName = state.finalNames[item.photo.uri],
                        editable = phase == Phase.Editing,
                        onEdit = { onEdit(item.photo.uri, it) },
                        onInclude = { onInclude(item.photo.uri, it) },
                        onRetry = { onRetry(item.photo.uri) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    when (phase) {
        Phase.Editing -> {}
        Phase.Renaming -> Dialog(onDismissRequest = {}) {
            Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
                Row(
                    Modifier.padding(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text(PreviewText.working(state.renameCount, state.copyCount))
                }
            }
        }
        is Phase.Done -> ResultDialog(phase.outcomes, consentHint, onOpenConsentSettings, onDone, learning, onToggleRule, onSaveRules, onDismissRules)
    }
}

@Composable
private fun ProgressHeader(state: PreviewState, onRetryFailed: () -> Unit) {
    val total = state.items.size
    val failed = state.items.count { it.status == ItemStatus.FAILED }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        if (state.analyzing) {
            Text("분석 중 ${state.done} / $total", style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(
                progress = { if (total == 0) 0f else state.done.toFloat() / total },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (failed == 0) "${total}장 분석 완료" else "${total}장 중 ${failed}장 실패",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                if (failed > 0 && !state.authFailed) TextButton(onClick = onRetryFailed) { Text("실패한 사진 다시 시도") }
            }
        }
    }
}

@Composable
private fun AuthBanner(onOpenSettings: () -> Unit, onRetryFailed: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 2.dp)) {
            Text(
                "API 키가 올바르지 않아 분석을 멈췄어요. 설정에서 키를 고친 뒤 다시 시도해 주세요.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Row {
                TextButton(onClick = onOpenSettings) { Text("설정 열기") }
                TextButton(onClick = onRetryFailed) { Text("다시 시도") }
            }
        }
    }
}

/** 갤러리에 원본이 없어 사본으로 저장될 사진이 있다는 안내. */
@Composable
private fun CopyNotice(text: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun ProposalRow(
    item: ProposalItem,
    finalName: String?,
    editable: Boolean,
    onEdit: (String) -> Unit,
    onInclude: (Boolean) -> Unit,
    onRetry: () -> Unit,
) {
    val settled = item.status == ItemStatus.READY || item.status == ItemStatus.FAILED
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
        Thumbnail(item.photo.uri, Modifier.padding(top = 2.dp).size(56.dp).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    item.photo.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.photo.copy) CopyBadge()
            }
            when (item.status) {
                ItemStatus.WAITING -> Text(
                    "대기 중",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ItemStatus.ANALYZING -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text("분석 중…", style = MaterialTheme.typography.bodyMedium)
                }
                ItemStatus.READY, ItemStatus.FAILED -> {
                    if (item.status == ItemStatus.FAILED) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                item.error ?: "실패했어요.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onRetry, enabled = editable) { Text("다시 시도") }
                        }
                    }
                    NameField(item, editable, onEdit)
                    NameHint(item, finalName)
                }
            }
        }
        Checkbox(
            checked = item.included,
            onCheckedChange = onInclude,
            enabled = editable && settled && item.base.isNotBlank(),
        )
    }
}

/** 이 사진은 이름을 바꾸는 것이 아니라 새 이름의 사본으로 저장된다는 표시. */
@Composable
private fun CopyBadge() {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(4.dp)) {
        Text(
            "사본으로 저장",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** 새 이름 칸. 확장자는 칸 안의 뒤쪽에 고정으로 보여 주고 고칠 수 없다. */
@Composable
private fun NameField(item: ProposalItem, editable: Boolean, onEdit: (String) -> Unit) {
    // 치는 글자가 한 박자 늦게 돌아와 한글 조합이 깨지지 않도록, 칸의 글자는 화면이 직접 들고 있는다.
    var text by remember { mutableStateOf(item.base) }
    // 사용자가 손대기 전까지만 AI의 제안을 받아 적는다.
    LaunchedEffect(item.base, item.edited) {
        if (!item.edited && text != item.base) text = item.base
    }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onEdit(it)
        },
        enabled = editable,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium,
        placeholder = { if (item.status == ItemStatus.FAILED) Text("직접 이름 적기", style = MaterialTheme.typography.bodyMedium) },
        suffix = { Text(item.ext, style = MaterialTheme.typography.bodyMedium) },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 칸에 적힌 것과 실제로 붙을 이름이 다를 때(번호가 붙거나 글자가 정리될 때) 알려 준다. */
@Composable
private fun NameHint(item: ProposalItem, finalName: String?) {
    if (!item.included || item.base.isBlank()) return
    val hint = when {
        finalName == null && FileNames.cleanBase(item.base).isBlank() -> "이름에 쓸 수 있는 글자가 없어요."
        // 폰의 저장소는 대소문자를 구분하지 않아서, 대소문자만 고친 이름은 같은 이름으로 친다.
        finalName == null && FileNames.fit(FileNames.cleanBase(item.base), item.ext) + item.ext != item.photo.name ->
            "대소문자만 다른 이름으로는 바꿀 수 없어요."
        finalName == null -> "지금 이름과 같아서 바꾸지 않아요."
        finalName != item.base + item.ext -> "실제 이름: $finalName"
        else -> return
    }
    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun RenameBar(state: PreviewState, phase: Phase, onRename: () -> Unit) {
    val count = state.finalNames.size
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
            if (state.usage != TokenUsage.ZERO) {
                Text(
                    String.format(Locale.KOREA, "사용한 토큰: 입력 %,d · 출력 %,d", state.usage.input, state.usage.output),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }
            Button(
                onClick = onRename,
                enabled = phase == Phase.Editing && !state.analyzing && count > 0,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (state.analyzing) "분석이 끝나면 바꿀 수 있어요" else PreviewText.confirm(state.renameCount, state.copyCount))
            }
        }
    }
}

@Composable
private fun ResultDialog(
    outcomes: List<RenameOutcome>,
    consentHint: Boolean,
    onOpenConsentSettings: () -> Unit,
    onDone: () -> Unit,
    learning: Learning,
    onToggleRule: (String) -> Unit,
    onSaveRules: () -> Unit,
    onDismissRules: () -> Unit,
) {
    val problems = remember(outcomes) { OutcomeText.problems(outcomes) }
    val note = remember(outcomes) { OutcomeText.renameNote(outcomes) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(OutcomeText.renameTitle(outcomes)) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (note.isNotEmpty()) Text(note)
                if (problems.isNotEmpty()) {
                    Text("하지 못한 사진 ${problems.size}장", style = MaterialTheme.typography.titleSmall)
                    problems.take(MAX_PROBLEMS).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (problems.size > MAX_PROBLEMS) {
                        Text("그 밖에 ${problems.size - MAX_PROBLEMS}장", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (consentHint) {
                    HorizontalDivider(Modifier.padding(top = 6.dp))
                    Text("매번 뜨는 허용 창을 없애려면 설정에서 켤 수 있어요.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onOpenConsentSettings) { Text("허용 창 설정 열기") }
                }
                RuleLearning(learning, onToggleRule, onSaveRules, onDismissRules)
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("확인") } },
    )
}

/**
 * 결과 창 아래쪽: 사용자가 고친 이름에서 찾은 이름 규칙을 보여 주고 저장할지 묻는다.
 * 찾는 중이거나 실패해도 결과와 [확인]은 그대로다.
 */
@Composable
private fun RuleLearning(learning: Learning, onToggle: (String) -> Unit, onSave: () -> Unit, onDismiss: () -> Unit) {
    if (learning == Learning.None) return
    HorizontalDivider(Modifier.padding(top = 6.dp))
    when (learning) {
        Learning.None -> {}
        Learning.Working -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Text("고친 이름에서 규칙을 찾는 중…", style = MaterialTheme.typography.bodySmall)
        }
        is Learning.Proposed -> ProposedRules(learning, onToggle, onSave, onDismiss)
        is Learning.Saved -> Text(
            if (learning.count > 0) "규칙 ${learning.count}개를 저장했어요. 설정의 '이름 규칙'에서 고치거나 지울 수 있어요."
            else "새로 저장된 규칙이 없어요. 이미 있는 규칙이거나 자리가 없어요.",
            style = MaterialTheme.typography.bodySmall,
        )
        is Learning.Notice -> Text(
            learning.text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ProposedRules(proposed: Learning.Proposed, onToggle: (String) -> Unit, onSave: () -> Unit, onDismiss: () -> Unit) {
    // 무엇이 체크됐는지는 여기서 기억하지 않는다. 화면이 다시 만들어져도 달라지지 않도록 받은 상태를 그대로 그린다.
    Text("이런 규칙을 찾았어요", style = MaterialTheme.typography.titleSmall)
    Text(
        "고친 이름을 보고 찾은 규칙이에요. 저장하면 다음부터 AI가 이름을 지을 때 지켜요.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    proposed.rules.forEach { rule ->
        val on = rule in proposed.checked
        Row(
            Modifier.fillMaxWidth()
                .toggleable(value = on, role = Role.Checkbox, onValueChange = { onToggle(rule) })
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = on, onCheckedChange = null)
            Text(rule, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onSave, enabled = proposed.checked.isNotEmpty()) { Text("선택한 규칙 저장") }
        TextButton(onClick = onDismiss) { Text("저장 안 함") }
    }
}

private const val MAX_PROBLEMS = 30
