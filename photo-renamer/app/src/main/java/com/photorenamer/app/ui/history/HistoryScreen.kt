@file:OptIn(ExperimentalMaterial3Api::class)

package com.photorenamer.app.ui.history

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.photorenamer.app.app
import com.photorenamer.app.history.RecordState
import com.photorenamer.app.history.RenameRecord
import com.photorenamer.app.ui.Thumbnail
import com.photorenamer.app.ui.WriteConsentEffect
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val app = LocalContext.current.app
    val vm: HistoryViewModel = viewModel { HistoryViewModel(app.media, app.history, workScope = app.scope) }
    val batches by vm.batches.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val consent by vm.consent.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.message.value = null
        }
    }
    WriteConsentEffect(consent, onShown = vm::onConsentShown, onResult = vm::onConsentResult)

    HistoryContent(batches, busy, snackbar, onBack = onBack, onUndo = vm::undo, onClear = vm::clear)
}

@Composable
fun HistoryContent(
    batches: List<Batch>,
    busy: Boolean,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onUndo: (List<RenameRecord>) -> Unit,
    onClear: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    var confirmClear by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("바꾼 기록") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") }
                },
                actions = {
                    if (batches.isNotEmpty()) TextButton(onClick = { confirmClear = true }, enabled = !busy) { Text("기록 지우기") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (batches.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("아직 바꾼 기록이 없어요.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                batches.forEach { batch ->
                    item(key = "batch-${batch.id}") {
                        BatchHeader(batch, zone, busy, onUndoAll = { onUndo(batch.records) })
                    }
                    items(batch.records, key = { "record-${it.id}" }) { record ->
                        RecordRow(record, busy, onUndo = { onUndo(listOf(record)) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("기록을 지울까요?") },
            text = { Text("기록을 지우면 원래 이름으로 되돌릴 수 없어요. 사진 파일과 지금 이름은 그대로 남아요.") },
            confirmButton = {
                TextButton(onClick = { confirmClear = false; onClear() }) { Text("지우기") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun BatchHeader(batch: Batch, zone: ZoneId, busy: Boolean, onUndoAll: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${formatTime(batch.time, zone)} · ${batch.records.size}장",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onUndoAll, enabled = batch.undoable && !busy) { Text("모두 되돌리기") }
        }
    }
}

@Composable
private fun RecordRow(record: RenameRecord, busy: Boolean, onUndo: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumbnail(record.uri, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                record.oldName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text(
                "→ ${record.newName}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when (record.state) {
            RecordState.RENAMED -> TextButton(onClick = onUndo, enabled = !busy) { Text("되돌리기") }
            RecordState.REVERTED -> StateLabel("되돌림", MaterialTheme.colorScheme.onSurfaceVariant)
            RecordState.MISSING -> StateLabel("파일 없음", MaterialTheme.colorScheme.error)
            RecordState.COPIED -> StateLabel("사본 저장", MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StateLabel(text: String, color: androidx.compose.ui.graphics.Color) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = color, modifier = Modifier.padding(horizontal = 12.dp))
}

private val THIS_YEAR = DateTimeFormatter.ofPattern("M월 d일 HH:mm")
private val OTHER_YEAR = DateTimeFormatter.ofPattern("yyyy년 M월 d일 HH:mm")

private fun formatTime(epochMs: Long, zone: ZoneId): String {
    val time = Instant.ofEpochMilli(epochMs).atZone(zone)
    return time.format(if (time.year == LocalDate.now(zone).year) THIS_YEAR else OTHER_YEAR)
}
