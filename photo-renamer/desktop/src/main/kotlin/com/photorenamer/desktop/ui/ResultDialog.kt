package com.photorenamer.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.photorenamer.app.rename.OutcomeText
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.app.ui.preview.Learning

private const val MAX_PROBLEMS = 8

/**
 * 이름을 바꾼 결과. 바꾸지 못한 사진은 이유와 함께 보여 준다.
 * 사용자가 AI의 이름을 고쳤으면 그 아래에 "이런 규칙을 찾았어요"가 이어진다. 골라서 저장하기 전에는 어떤 규칙도 저장되지 않는다.
 */
@Composable
fun ResultDialog(
    outcomes: List<RenameOutcome>,
    learning: Learning,
    onToggleRule: (String) -> Unit,
    onSaveRules: () -> Unit,
    onDismissRules: () -> Unit,
    onDone: () -> Unit,
) {
    val problems = remember(outcomes) { OutcomeText.problems(outcomes) }
    val note = remember(outcomes) { OutcomeText.renameNote(outcomes) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(OutcomeText.renameTitle(outcomes)) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (note.isNotEmpty()) Text(note)
                if (problems.isNotEmpty()) {
                    Text("하지 못한 사진 ${problems.size}장", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                    problems.take(MAX_PROBLEMS).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (problems.size > MAX_PROBLEMS) {
                        Text("그 밖에 ${problems.size - MAX_PROBLEMS}장", style = MaterialTheme.typography.bodySmall)
                    }
                }
                RuleLearning(learning, onToggleRule, onSaveRules, onDismissRules)
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text("확인") } },
    )
}

@Composable
private fun RuleLearning(learning: Learning, onToggle: (String) -> Unit, onSave: () -> Unit, onDismiss: () -> Unit) {
    if (learning == Learning.None) return
    HorizontalDivider(Modifier.padding(top = 8.dp, bottom = 4.dp))
    when (learning) {
        Learning.None -> Unit
        Learning.Working -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Text("고친 이름에서 규칙을 찾는 중…", style = MaterialTheme.typography.bodySmall)
        }

        is Learning.Saved -> Text(
            if (learning.count > 0) "규칙 ${learning.count}개를 저장했어요. 설정의 '이름 규칙'에서 고치거나 지울 수 있어요."
            else "새로 저장된 규칙이 없어요. 이미 있는 규칙이거나 자리가 없어요.",
            style = MaterialTheme.typography.bodySmall,
        )

        is Learning.Notice -> Text(learning.text, style = MaterialTheme.typography.bodySmall)
        is Learning.Proposed -> ProposedRules(learning, onToggle, onSave, onDismiss)
    }
}

@Composable
private fun ProposedRules(proposed: Learning.Proposed, onToggle: (String) -> Unit, onSave: () -> Unit, onDismiss: () -> Unit) {
    Text("이런 규칙을 찾았어요", style = MaterialTheme.typography.titleSmall)
    Text(
        "고친 이름을 보고 찾은 규칙이에요. 저장하면 다음부터 AI가 이름을 지을 때 지켜요.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    proposed.rules.forEach { rule ->
        val checked = rule in proposed.checked
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle(rule) })
                .testTag("rule:$rule"),
        ) {
            Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(8.dp))
            Text(rule, style = MaterialTheme.typography.bodyMedium)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = onSave, enabled = proposed.checked.isNotEmpty()) { Text("선택한 규칙 저장") }
        TextButton(onClick = onDismiss) { Text("저장 안 함") }
    }
}
