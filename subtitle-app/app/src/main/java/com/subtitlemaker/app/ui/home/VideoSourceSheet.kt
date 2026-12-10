package com.subtitlemaker.app.ui.home

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.subtitlemaker.app.share.VideoSource
import com.subtitlemaker.app.share.VideoSourceFinder
import com.subtitlemaker.app.share.VideoSources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class SourceRow(val source: VideoSource, val icon: ImageBitmap?)

/**
 * "동영상 가져오기": 파일 관리자(예: 파일관리자 +)·갤러리 등 동영상을 골라 줄 앱을 이 앱 안에서 고른다.
 * 고르기 화면이 없는 파일 관리자는 앱을 열어 주고 "공유"로 보내게 안내한다. 마지막에 쓴 곳([lastUsed])이 맨 앞.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoSourceSheet(lastUsed: String?, onDismiss: () -> Unit, onPick: (VideoSource) -> Unit) {
    val context = LocalContext.current
    var rows by remember { mutableStateOf<List<SourceRow>?>(null) }
    LaunchedEffect(Unit) {
        rows = withContext(Dispatchers.IO) {
            val (pickers, apps) = VideoSourceFinder.find(context)
            VideoSources.arrange(pickers, apps, context.packageName, lastUsed).map { SourceRow(it, iconOf(context, it)) }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding()) {
            Text("동영상 가져오기", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp))
            Text(
                "파일 관리자에서 바로 골라 오거나, 파일 관리자를 열어 공유로 보낼 수 있어요.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
            val list = rows
            if (list == null) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                LazyColumn {
                    items(list, key = { it.source.key }) { row ->
                        ListItem(
                            supportingContent = { Text(hintOf(row.source) + if (row.source.key == lastUsed) " · 최근 사용" else "") },
                            leadingContent = {
                                val icon = row.icon
                                if (icon != null) {
                                    Image(icon, contentDescription = null, modifier = Modifier.size(40.dp))
                                } else {
                                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(40.dp))
                                }
                            },
                            modifier = Modifier.clickable { onPick(row.source) },
                        ) { Text(row.source.label) }
                    }
                }
            }
        }
    }
}

/** 고르기 화면이 없는 파일 관리자를 열기 전 안내. */
@Composable
fun OpenAppGuide(app: VideoSource.OpenApp, onOpen: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${app.label}에서 보내 주세요") },
        text = {
            Text(
                "1. ${app.label}에서 동영상을 길게 눌러 고르세요(여러 개도 돼요).\n" +
                    "2. '공유'를 누르고 '자막 번역기'를 고르세요.\n\n" +
                    "'다른 앱으로 열기'에서 '자막 번역기'를 골라도 돼요. 보내면 이 앱으로 돌아와 자막 만들기를 시작해요.",
            )
        },
        confirmButton = { TextButton(onClick = onOpen) { Text("${app.label} 열기") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}

private fun hintOf(source: VideoSource): String = when (source) {
    is VideoSource.Picker -> "이 앱에서 동영상을 골라요"
    is VideoSource.OpenApp -> "앱을 열어 공유로 보내요"
    VideoSource.System -> "안드로이드 기본 선택기 · 앱을 다시 켜도 계속 읽어요"
}

private fun iconOf(context: Context, source: VideoSource): ImageBitmap? {
    val packages = when (source) {
        is VideoSource.Picker -> listOf(source.packageName)
        is VideoSource.OpenApp -> listOf(source.packageName)
        VideoSource.System -> listOf("com.google.android.documentsui", "com.android.documentsui")
    }
    return packages.firstNotNullOfOrNull { pkg ->
        runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
    }
}
