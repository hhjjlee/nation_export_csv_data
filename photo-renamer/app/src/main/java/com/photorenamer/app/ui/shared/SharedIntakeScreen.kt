@file:OptIn(ExperimentalMaterial3Api::class)

package com.photorenamer.app.ui.shared

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.photorenamer.app.app
import com.photorenamer.app.ui.gallery.PhotoAccess
import com.photorenamer.app.ui.gallery.hasMediaLocation
import com.photorenamer.app.ui.gallery.photoAccess
import com.photorenamer.app.ui.gallery.photoPermissions

/**
 * 다른 앱에서 넘겨받은 사진을 확인하는, 잠깐 지나가는 화면.
 * 사진 접근 권한이 없으면 한 번 묻고(거절해도 계속한다), 사진마다 갤러리의 원본을 찾은 뒤 미리보기로 넘어간다.
 * 여기서는 아무것도 바꾸거나 저장하지 않는다.
 */
@Composable
fun SharedIntakeScreen(onPreview: () -> Unit, onHome: () -> Unit, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val batch = remember { app.sharedBatch }
    if (batch == null) {
        // 앱이 다시 만들어져 넘겨받은 사진을 잃었다. 아무것도 바뀌지 않았으니 홈으로 가면 된다.
        LaunchedEffect(Unit) { onHome() }
        return
    }
    val vm: SharedIntakeViewModel = viewModel { SharedIntakeViewModel(batch, app.sharedPhotos, app.settings) }
    val state by vm.state.collectAsStateWithLifecycle()

    var asked by rememberSaveable { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // 허용하든 거절하든 계속한다. 거절하면 원본을 찾을 수 없어 사본으로 저장하게 된다.
        vm.start()
    }
    LaunchedEffect(Unit) {
        if (asked) return@LaunchedEffect
        asked = true
        val access = photoAccess(context)
        // "선택한 사진만 허용"인 사람에게는 다시 묻지 않는다(물으면 사진을 고르는 창이 매번 뜬다).
        val shouldAsk = access == PhotoAccess.NONE || (access == PhotoAccess.FULL && !hasMediaLocation(context))
        if (shouldAsk) permissionLauncher.launch(photoPermissions()) else vm.start()
    }
    // 설정에서 API 키를 넣고 돌아오면 이어서 진행한다.
    LifecycleResumeEffect(Unit) {
        vm.recheckKey()
        onPauseOrDispose { }
    }
    val ready = state as? IntakeState.Ready
    LaunchedEffect(ready) {
        if (ready != null) {
            app.previewSession = ready.session
            onPreview()
        }
    }

    SharedIntakeContent(state = state, onHome = onHome, onOpenSettings = onOpenSettings, onConfirm = vm::confirm)
}

@Composable
fun SharedIntakeContent(state: IntakeState, onHome: () -> Unit, onOpenSettings: () -> Unit, onConfirm: () -> Unit = {}) {
    Scaffold(topBar = { TopAppBar(title = { Text("넘겨받은 사진") }) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (state) {
                IntakeState.Empty -> {
                    Text("받을 수 있는 사진이 없어요", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "이미지가 아니거나, 넘겨준 앱이 읽게 해 주지 않은 파일이에요. 아무것도 바뀌거나 저장되지 않았어요.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onHome) { Text("홈으로") }
                }
                is IntakeState.Unvouched -> {
                    Text("직접 보낸 사진이 맞나요?", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "넘겨받은 사진 ${state.total}장 가운데 ${state.count}장은, 보낸 앱이 그 사진을 읽을 권한을 함께 넘겨주지 않았어요. " +
                            "보통의 '공유'에서는 드문 일이에요. 방금 직접 보낸 사진이 맞을 때만 계속해 주세요. " +
                            "아직 아무 사진도 읽거나 AI에 보내지 않았어요.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = onHome) { Text("취소") }
                        Button(onClick = onConfirm) { Text("계속") }
                    }
                }
                is IntakeState.Checking -> Checking(state.done, state.total)
                // 키를 기다리는 동안과 미리보기로 넘어가는 순간에는 확인이 끝난 모습을 보여 준다.
                is IntakeState.NeedKey, is IntakeState.Ready -> Checking(done = 1, total = 1, label = "사진 확인을 마쳤어요.")
            }
        }
    }

    if (state is IntakeState.NeedKey) {
        AlertDialog(
            onDismissRequest = onHome,
            title = { Text("API 키가 필요해요") },
            text = { Text("제목을 지으려면 설정에 ${state.engine.label} API 키를 넣어야 해요.") },
            confirmButton = { TextButton(onClick = onOpenSettings) { Text("설정 열기") } },
            dismissButton = { TextButton(onClick = onHome) { Text("닫기") } },
        )
    }
}

@Composable
private fun Checking(done: Int, total: Int, label: String = "사진 ${total}장을 확인하는 중…") {
    Text(label, style = MaterialTheme.typography.titleMedium)
    LinearProgressIndicator(
        progress = { if (total == 0) 0f else done.toFloat() / total },
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        "갤러리에 같은 사진이 있는지 찾고 있어요. 있으면 그 사진의 이름을 바꾸고, 없으면 새 이름의 사본으로 저장해요.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}
