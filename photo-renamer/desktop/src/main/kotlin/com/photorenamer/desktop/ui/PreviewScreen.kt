package com.photorenamer.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.photorenamer.app.naming.FileNames
import com.photorenamer.app.rename.ItemStatus
import com.photorenamer.app.rename.PreviewState
import com.photorenamer.app.rename.PreviewText
import com.photorenamer.app.rename.ProposalItem
import com.photorenamer.app.ui.preview.Phase
import com.photorenamer.app.ui.preview.PreviewViewModel
import com.photorenamer.desktop.AppGraph
import java.util.Locale

/**
 * 새 이름을 보고 고치는 화면. [N장 이름 바꾸기]를 누르기 전에는 어떤 파일 이름도 바뀌지 않는다.
 * 폰에서는 그 뒤에 시스템의 허용 창이 한 번 더 뜨지만, 윈도우에는 그런 창이 없어 이 버튼이 곧 확인이다.
 */
@Composable
fun PreviewScreen(vm: PreviewViewModel, graph: AppGraph, onBack: () -> Unit, onSettings: () -> Unit) {
    val state by vm.state.collectAsState()
    val phase by vm.phase.collectAsState()
    val consent by vm.consent.collectAsState()
    val message by vm.message.collectAsState()
    val historyProblem by graph.historyProblem.collectAsState()
    val learning by vm.learning.collectAsState()

    // 사용자가 버튼을 눌러 생긴 요청이다. 따로 물어볼 시스템 창이 없으니 그대로 진행한다.
    LaunchedEffect(consent) { if (consent != null) vm.onConsentResult(true) }

    (phase as? Phase.Done)?.let { done ->
        ResultDialog(
            outcomes = done.outcomes,
            learning = learning,
            onToggleRule = vm::toggleRule,
            onSaveRules = vm::saveRules,
            onDismissRules = vm::dismissRules,
            onDone = onBack,
        )
    }

    val editable = phase == Phase.Editing
    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
        ) {
            // 이름을 바꾸는 중에는 나갈 수 없다. 끝난 뒤에는 결과 창의 [확인]으로 나간다.
            TextButton(onClick = onBack, enabled = editable) { Text("뒤로") }
            Text("새 이름 미리보기", style = MaterialTheme.typography.titleLarge)
        }
        HorizontalDivider()
        ProgressHeader(state, onRetryFailed = vm::retryFailed)
        if (state.authFailed) AuthBanner(onSettings, vm::retryFailed)

        val listState = rememberLazyListState()
        Box(Modifier.weight(1f)) {
            LazyColumn(state = listState, contentPadding = PaddingValues(end = 12.dp), modifier = Modifier.fillMaxSize()) {
                items(state.items, key = { it.photo.uri }) { item ->
                    ProposalRow(
                        item = item,
                        finalName = state.finalNames[item.photo.uri],
                        editable = editable,
                        graph = graph,
                        onEdit = { vm.edit(item.photo.uri, it) },
                        onInclude = { vm.setIncluded(item.photo.uri, it) },
                        onRetry = { vm.retry(item.photo.uri) },
                    )
                    HorizontalDivider()
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp))
        }
        RenameBar(state, phase, onRename = vm::requestRename)
        (message ?: historyProblem)?.let { text ->
            MessageBar(text, onDismiss = { if (message != null) vm.message.value = null else graph.historyProblem.value = null })
        }
    }
}

@Composable
private fun ProgressHeader(state: PreviewState, onRetryFailed: () -> Unit) {
    val total = state.items.size
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.analyzing) {
            Text("분석 중 ${state.done} / $total", style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(progress = { if (total == 0) 0f else state.done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
        } else {
            val failed = state.items.count { it.status == ItemStatus.FAILED }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (failed == 0) "${total}장 분석 완료" else "${total}장 중 ${failed}장 실패",
                    style = MaterialTheme.typography.titleSmall,
                )
                if (failed > 0 && !state.authFailed) TextButton(onClick = onRetryFailed) { Text("실패한 사진 다시 시도") }
            }
        }
    }
}

@Composable
private fun AuthBanner(onSettings: () -> Unit, onRetryFailed: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp)) {
            Text(
                "API 키가 올바르지 않아 분석을 멈췄어요. 설정에서 키를 고친 뒤 다시 시도해 주세요.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(vertical = 10.dp),
            )
            TextButton(onClick = onSettings) { Text("설정 열기") }
            TextButton(onClick = onRetryFailed) { Text("다시 시도") }
        }
    }
}

@Composable
private fun ProposalRow(
    item: ProposalItem,
    finalName: String?,
    editable: Boolean,
    graph: AppGraph,
    onEdit: (String) -> Unit,
    onInclude: (Boolean) -> Unit,
    onRetry: () -> Unit,
) {
    val settled = item.status == ItemStatus.READY || item.status == ItemStatus.FAILED
    val name = item.photo.name
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.Top) {
        Thumb(item.photo.uri, name, graph, Modifier.padding(top = 2.dp).size(72.dp).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f).padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "지금 이름: $name",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            when (item.status) {
                ItemStatus.WAITING -> Text("대기 중", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ItemStatus.ANALYZING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            TextButton(onClick = onRetry, enabled = editable, modifier = Modifier.testTag("retry:$name")) { Text("다시 시도") }
                        }
                    }
                    NameField(item, editable, onEdit)
                    NameHint(item, finalName)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 8.dp)) {
            Checkbox(
                checked = item.included,
                onCheckedChange = onInclude,
                enabled = editable && settled && item.base.isNotBlank(),
                modifier = Modifier.testTag("include:$name"),
            )
            Text("바꾸기", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 8.dp))
        }
    }
}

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
        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().testTag("name:${item.photo.name}"),
    )
}

/** 칸에 적힌 것과 실제로 붙을 이름이 다를 때(번호가 붙거나 글자가 정리될 때) 알려 준다. */
@Composable
private fun NameHint(item: ProposalItem, finalName: String?) {
    if (!item.included || item.base.isBlank()) return
    val hint = when {
        finalName == null && FileNames.cleanBase(item.base).isBlank() -> "이름에 쓸 수 있는 글자가 없어요."
        // 윈도우는 파일 이름의 대소문자를 구분하지 않아서, 대소문자만 고친 이름은 같은 이름으로 친다.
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
    Surface(tonalElevation = 3.dp) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "버튼을 누르면 체크한 사진의 이름이 제자리에서 바뀌어요. 기록 화면에서 되돌릴 수 있어요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.usage.input + state.usage.output > 0) {
                    Text(
                        String.format(Locale.KOREA, "사용한 토큰: 입력 %,d · 출력 %,d", state.usage.input, state.usage.output),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (phase == Phase.Renaming) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(PreviewText.working(state.renameCount, state.copyCount), style = MaterialTheme.typography.bodyMedium)
            } else {
                Button(onClick = onRename, enabled = phase == Phase.Editing && !state.analyzing && state.renameCount > 0) {
                    Text(if (state.analyzing) "분석이 끝나면 바꿀 수 있어요" else PreviewText.confirm(state.renameCount, state.copyCount))
                }
            }
        }
    }
}
