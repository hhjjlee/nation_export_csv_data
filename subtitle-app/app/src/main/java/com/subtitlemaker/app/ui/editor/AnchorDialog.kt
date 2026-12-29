package com.subtitlemaker.app.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.TimeText
import com.subtitlemaker.app.sync.AnchorScope
import com.subtitlemaker.app.sync.SyncText

private val SCOPES = listOf(
    AnchorScope.FROM_HERE to "이 줄부터 뒤의 자막 모두 (추천)",
    AnchorScope.EVERYTHING to "자막 전체",
    AnchorScope.ONLY_THIS to "이 줄만",
)

/** [seg] 줄을 [positionMs](단추를 누른 순간의 재생 위치)에 맞출지, 어디까지 함께 옮길지 묻는다. */
@Composable
fun AnchorDialog(seg: Segment, positionMs: Long, onDismiss: () -> Unit, onConfirm: (AnchorScope) -> Unit) {
    var scope by remember { mutableStateOf(AnchorScope.FROM_HERE) }
    val delta = positionMs - seg.startMs
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("이 줄을 지금 재생 위치에 맞출까요?") },
        text = {
            // 화면이 작거나 눕혀 있으면 다 들어가지 않으니 밀어 볼 수 있게 한다.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(seg.korean ?: seg.source, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "지금 자막 ${TimeText.format(seg.startMs)}\n재생 위치 ${TimeText.format(positionMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    if (delta == 0L) "이미 재생 위치에 있어요." else "이 줄이 ${SyncText.delta(delta)} 뜨게 돼요.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Column {
                    SCOPES.forEach { (value, label) ->
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = scope == value, onClick = { scope = value }, role = Role.RadioButton)
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = scope == value, onClick = null)
                            Text(label, Modifier.padding(start = 8.dp))
                        }
                    }
                }
                Text(
                    "이 대사가 막 시작되는 곳에서 영상을 멈추고 누르면 가장 정확해요. 맞춘 뒤 ‘자동으로 맞추기’를 누르면 작은 어긋남도 다듬어 줘요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(scope) }, enabled = delta != 0L) { Text("맞추기") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}
