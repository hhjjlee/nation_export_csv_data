package com.subtitlemaker.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.export.BatchRename
import com.subtitlemaker.app.export.RenameRule

/**
 * 고른 작업들의 이름 한꺼번에 바꾸기: 새 이름 + 번호, 찾아 바꾸기, 앞·뒤에 붙이기를 함께 쓸 수 있고 바뀔 이름을 미리 보여 준다.
 * [onConfirm]의 두 번째 값: 원본 동영상 파일 이름도 바꿀지.
 */
@Composable
internal fun RenameDialog(jobs: List<Job>, onDismiss: () -> Unit, onConfirm: (RenameRule, Boolean) -> Unit) {
    var newBase by rememberSaveable { mutableStateOf("") }
    var find by rememberSaveable { mutableStateOf("") }
    var replace by rememberSaveable { mutableStateOf("") }
    var prefix by rememberSaveable { mutableStateOf("") }
    var suffix by rememberSaveable { mutableStateOf("") }
    var originals by rememberSaveable { mutableStateOf(true) }
    val rule = RenameRule(prefix = prefix, suffix = suffix, find = find, replace = replace, newBase = newBase)
    val preview = remember(jobs, rule) { BatchRename.apply(jobs.map { it.displayName }, rule) }
    val changed = jobs.zip(preview).count { (j, n) -> j.displayName != n }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("이름 바꾸기 (${jobs.size}개)") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Field("새 이름 (뒤에 _01, _02 … 번호)", newBase) { newBase = it }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field("찾을 글자", find, Modifier.weight(1f)) { find = it }
                    Field("바꿀 글자", replace, Modifier.weight(1f)) { replace = it }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field("앞에 붙이기", prefix, Modifier.weight(1f)) { prefix = it }
                    Field("뒤에 붙이기", suffix, Modifier.weight(1f)) { suffix = it }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = originals, onCheckedChange = { originals = it })
                    Column {
                        Text("원본 동영상 파일 이름도 바꾸기", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "안드로이드가 허락을 한 번 물어요. 자막 입힌 영상(SUB_…)은 늘 함께 바뀌어요.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text("미리 보기", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
                Column(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
                    jobs.zip(preview).forEach { (j, n) ->
                        Text(
                            if (j.displayName == n) "$n (그대로)" else "${j.displayName} → $n",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (j.displayName == n) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !rule.isEmpty && changed > 0, onClick = { onConfirm(rule, originals) }) { Text("바꾸기 ($changed)") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

@Composable
private fun Field(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = modifier)
}
