package com.subtitlemaker.app.ui.home

import com.subtitlemaker.app.R
import androidx.compose.ui.res.stringResource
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
import com.subtitlemaker.app.share.Pins
import com.subtitlemaker.app.ui.AppIcons
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class SourceRow(val source: VideoSource, val icon: ImageBitmap?)

private fun packageOf(source: VideoSource): String? = when (source) {
    is VideoSource.Picker -> source.packageName
    is VideoSource.OpenApp -> source.packageName
    VideoSource.System -> null
}

/**
 * "동영상 가져오기": 파일 관리자(예: 파일관리자 +)·갤러리 등 동영상을 골라 줄 앱을 이 앱 안에서 고른다.
 * 고르기 화면이 없는 파일 관리자는 앱을 열어 주고 "공유"로 보내게 안내한다.
 * 맨 앞은 고정한 곳([pinned]), 그다음 마지막에 쓴 곳([lastUsed]). "목록 편집"에서 고정·순서·앱 추가·빼기를 한다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoSourceSheet(
    lastUsed: String?,
    pinned: List<String>,
    addedApps: List<String>,
    onPinnedChange: (List<String>) -> Unit,
    onAddedChange: (added: List<String>, pinned: List<String>) -> Unit,
    onDismiss: () -> Unit,
    onPick: (VideoSource) -> Unit,
) {
    val context = LocalContext.current
    var rows by remember { mutableStateOf<List<SourceRow>?>(null) }
    var editing by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(pinned, addedApps) {
        rows = withContext(Dispatchers.IO) {
            val (pickers, apps) = VideoSourceFinder.find(context)
            val added = VideoSourceFinder.added(context, addedApps)
            VideoSources.arrange(pickers, apps, context.packageName, lastUsed, pinned, added).map { SourceRow(it, iconOf(context, it)) }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("동영상 가져오기", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { editing = !editing }) { Text(if (editing) "완료" else "목록 편집") }
            }
            Text(
                if (editing) "핀을 눌러 자주 쓰는 앱을 맨 위에 고정하고, 화살표로 순서를 바꿔요."
                else "파일 관리자에서 바로 골라 오거나, 파일 관리자를 열어 공유로 보낼 수 있어요.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
            val list = rows
            if (list == null) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                // 목록에 실제로 있는 고정만(지워진 앱·쓰이지 않는 열쇠는 순서 바꾸기에서 뺀다).
                val live = pinned.filter { k -> list.any { it.source.key == k } }
                LazyColumn {
                    items(list, key = { it.source.key }) { row ->
                        val key = row.source.key
                        val isPinned = key in pinned
                        val pkg = packageOf(row.source)
                        val isAdded = pkg != null && pkg in addedApps
                        ListItem(
                            supportingContent = {
                                Text(
                                    hintOf(row.source) + when {
                                        isPinned -> " · 고정됨"
                                        key == lastUsed -> " · 최근 사용"
                                        else -> ""
                                    },
                                )
                            },
                            leadingContent = {
                                val icon = row.icon
                                if (icon != null) {
                                    Image(icon, contentDescription = null, modifier = Modifier.size(40.dp))
                                } else {
                                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(40.dp))
                                }
                            },
                            trailingContent = if (!editing) null else {
                                {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (isPinned) {
                                            IconButton(onClick = { onPinnedChange(Pins.move(live, key, -1)) }, enabled = live.indexOf(key) > 0) {
                                                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "위로")
                                            }
                                            IconButton(onClick = { onPinnedChange(Pins.move(live, key, 1)) }, enabled = live.indexOf(key) < live.size - 1) {
                                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "아래로")
                                            }
                                        }
                                        IconButton(onClick = { onPinnedChange(Pins.toggle(live, key)) }) {
                                            Icon(
                                                AppIcons.Pin,
                                                contentDescription = if (isPinned) "고정 풀기" else "맨 위에 고정",
                                                tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                            )
                                        }
                                        if (isAdded) {
                                            TextButton(onClick = {
                                                onAddedChange(addedApps - pkg, pinned - listOf("picker:$pkg", "app:$pkg"))
                                            }) { Text("빼기") }
                                        }
                                    }
                                }
                            },
                            modifier = if (editing) Modifier else Modifier.clickable { onPick(row.source) },
                        ) { Text(row.source.label) }
                    }
                    if (editing) {
                        item {
                            TextButton(onClick = { adding = true }, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                                Icon(Icons.Filled.Add, contentDescription = null)
                                Text("앱 추가", modifier = Modifier.padding(start = 6.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    if (adding) {
        AddAppDialog(
            exclude = rows.orEmpty().mapNotNull { packageOf(it.source) }.toSet(),
            onDismiss = { adding = false },
            onAdd = { app ->
                adding = false
                // 고르기 화면이 있는 앱이면 그쪽 줄이 생기므로, 두 열쇠를 모두 고정해 둔다(없는 쪽은 무시된다).
                val keys = listOf("picker:${app.packageName}", "app:${app.packageName}").filter { it !in pinned }
                onAddedChange((addedApps + app.packageName).distinct(), pinned + keys)
            },
        )
    }
}

/** 설치된 앱 중에서 골라 "동영상 가져오기"에 더한다. 이름으로 찾을 수 있다. */
@Composable
private fun AddAppDialog(exclude: Set<String>, onDismiss: () -> Unit, onAdd: (VideoSource.OpenApp) -> Unit) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<SourceRow>?>(null) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            VideoSourceFinder.launchableApps(context).filter { it.packageName !in exclude }.map { SourceRow(it, iconOf(context, it)) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("앱 추가") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("앱 이름") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth(),
                )
                val list = apps
                if (list == null) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    val shown = list.filter { query.isBlank() || it.source.label.contains(query.trim(), ignoreCase = true) }
                    if (shown.isEmpty()) Text("찾는 앱이 없어요.", modifier = Modifier.padding(vertical = 16.dp))
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(shown, key = { it.source.key }) { row ->
                            ListItem(
                                leadingContent = {
                                    row.icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(32.dp)) }
                                },
                                modifier = Modifier.clickable { onAdd(row.source as VideoSource.OpenApp) },
                            ) { Text(row.source.label) }
                        }
                    }
                }
                Text(
                    "고르기 화면이 없는 앱은 열어 드리고, 그 앱에서 '공유'로 보내 주시면 돼요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("닫기") } },
    )
}

/** 고르기 화면이 없는 파일 관리자를 열기 전 안내. */
@Composable
fun OpenAppGuide(app: VideoSource.OpenApp, onOpen: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${app.label}에서 보내 주세요") },
        text = {
            val name = stringResource(R.string.app_name)
            Text(
                "1. ${app.label}에서 동영상을 길게 눌러 고르세요(여러 개도 돼요).\n" +
                    "2. '공유'를 누르고 '$name'를 고르세요.\n\n" +
                    "'다른 앱으로 열기'에서 '$name'를 골라도 돼요. 보내면 이 앱으로 돌아와 자막 만들기를 시작해요.",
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
