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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.photorenamer.app.history.RecordState
import com.photorenamer.app.history.RenameRecord
import com.photorenamer.app.ui.history.Batch
import com.photorenamer.app.ui.history.HistoryViewModel
import com.photorenamer.desktop.AppGraph
import com.photorenamer.desktop.files.FileRef
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 이름을 바꾼 기록. 묶음 전체나 한 장을 원래 이름으로 되돌린다.
 * [기록 지우기]는 기록만 지운다. 사진 파일과 지금 이름은 그대로다.
 */
@Composable
fun HistoryScreen(vm: HistoryViewModel, graph: AppGraph, onBack: () -> Unit) {
    val batches by vm.batches.collectAsState()
    val busy by vm.busy.collectAsState()
    val consent by vm.consent.collectAsState()
    val message by vm.message.collectAsState()
    val historyProblem by graph.historyProblem.collectAsState()
    var confirmClear by remember { mutableStateOf(false) }

    // [되돌리기]를 누른 것이 곧 확인이다. 윈도우에는 따로 뜨는 허용 창이 없다.
    LaunchedEffect(consent) { if (consent != null) vm.onConsentResult(true) }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("기록을 지울까요?") },
            text = { Text("기록을 지우면 원래 이름으로 되돌릴 수 없어요. 사진 파일과 지금 이름은 그대로 남아요.") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; vm.clear() }) { Text("지우기") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("취소") } },
        )
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
        ) {
            TextButton(onClick = onBack) { Text("뒤로") }
            Text("바꾼 기록", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (batches.isNotEmpty()) TextButton(onClick = { confirmClear = true }, enabled = !busy) { Text("기록 지우기") }
        }
        HorizontalDivider()
        if (batches.isEmpty()) {
            CenterNote("아직 바꾼 기록이 없어요.", "이름을 바꾸면 여기에 남고, 언제든 원래 이름으로 되돌릴 수 있어요.", Modifier.weight(1f))
        } else {
            val listState = rememberLazyListState()
            Box(Modifier.weight(1f)) {
                LazyColumn(state = listState, contentPadding = PaddingValues(end = 12.dp), modifier = Modifier.fillMaxSize()) {
                    batches.forEach { batch ->
                        item(key = "batch:${batch.id}") {
                            BatchHeader(batch, graph.zone, graph, busy, onUndoAll = { vm.undo(batch.records) })
                        }
                        items(batch.records, key = { it.id }) { record ->
                            RecordRow(record, graph, busy, onUndo = { vm.undo(listOf(record)) })
                        }
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp))
            }
        }
        (message ?: historyProblem)?.let { text ->
            MessageBar(text, onDismiss = { if (message != null) vm.message.value = null else graph.historyProblem.value = null })
        }
    }
}

@Composable
private fun BatchHeader(batch: Batch, zone: ZoneId, graph: AppGraph, busy: Boolean, onUndoAll: () -> Unit) {
    // 한 묶음은 보통 한 폴더에서 나온다. 여러 폴더면 첫 폴더와 "외"로 줄인다.
    val folders = remember(batch) { batch.records.mapNotNull { FileRef.decode(it.uri)?.folder }.distinct() }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text("${formatTime(batch.time, zone, graph)} · ${batch.records.size}장", style = MaterialTheme.typography.titleSmall)
                if (folders.isNotEmpty()) {
                    Text(
                        if (folders.size == 1) folders.first() else "${folders.first()} 외 ${folders.size - 1}곳",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.StartEllipsis,
                    )
                }
            }
            TextButton(onClick = onUndoAll, enabled = batch.undoable && !busy) { Text("모두 되돌리기") }
        }
    }
}

@Composable
private fun RecordRow(record: RenameRecord, graph: AppGraph, busy: Boolean, onUndo: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Thumb(record.uri, record.newName, graph, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                record.oldName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text("→ ${record.newName}", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        when (record.state) {
            RecordState.RENAMED -> TextButton(onClick = onUndo, enabled = !busy, modifier = Modifier.testTag("undo:${record.newName}")) { Text("되돌리기") }
            RecordState.REVERTED -> StateLabel("되돌림", MaterialTheme.colorScheme.onSurfaceVariant)
            RecordState.MISSING -> StateLabel("파일 없음", MaterialTheme.colorScheme.error)
            RecordState.COPIED -> StateLabel("사본 저장", MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StateLabel(text: String, color: Color) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = color, modifier = Modifier.padding(horizontal = 12.dp))
}

private val THIS_YEAR = DateTimeFormatter.ofPattern("M월 d일 HH:mm")
private val OTHER_YEAR = DateTimeFormatter.ofPattern("yyyy년 M월 d일 HH:mm")

private fun formatTime(epochMs: Long, zone: ZoneId, graph: AppGraph): String {
    val time = Instant.ofEpochMilli(epochMs).atZone(zone)
    return time.format(if (time.year == graph.today().year) THIS_YEAR else OTHER_YEAR)
}
