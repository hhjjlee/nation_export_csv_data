package com.subtitlemaker.app.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.TimeText

/** 한 줄의 원문·한국어·시작·끝을 고친다. */
@Composable
fun SegmentEditDialog(
    segment: Segment,
    onDismiss: () -> Unit,
    onSave: (startMs: Long, endMs: Long, source: String, korean: String?) -> Unit,
) {
    var source by remember { mutableStateOf(segment.source) }
    var korean by remember { mutableStateOf(segment.korean.orEmpty()) }
    var start by remember { mutableStateOf(TimeText.format(segment.startMs)) }
    var end by remember { mutableStateOf(TimeText.format(segment.endMs)) }
    val startMs = TimeText.parse(start)
    val endMs = TimeText.parse(end)
    val timesOk = startMs != null && endMs != null && endMs > startMs

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("자막 고치기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(start, { start = it }, label = { Text("시작") }, singleLine = true, isError = startMs == null, modifier = Modifier.weight(1f))
                    OutlinedTextField(end, { end = it }, label = { Text("끝") }, singleLine = true, isError = endMs == null || !timesOk, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(source, { source = it }, label = { Text("원문") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(korean, { korean = it }, label = { Text("한국어") }, modifier = Modifier.fillMaxWidth())
                if (!timesOk) Text("끝 시간은 시작보다 뒤여야 해요. 예: 00:01:02,500")
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(startMs!!, endMs!!, source.trim(), korean.trim().ifEmpty { null }) },
                enabled = timesOk && source.isNotBlank(),
            ) { Text("저장") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}
