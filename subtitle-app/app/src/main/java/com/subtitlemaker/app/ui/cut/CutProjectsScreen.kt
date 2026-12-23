@file:OptIn(ExperimentalMaterial3Api::class)

package com.subtitlemaker.app.ui.cut

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.subtitlemaker.app.app
import com.subtitlemaker.app.capture.FrameReader
import com.subtitlemaker.app.cut.CutProject
import com.subtitlemaker.app.ui.AppIcons
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 저장해 둔 편집 목록: 눌러서 이어서 편집, ⋮로 이름 바꾸기·지우기, 아래 단추로 새로 편집. */
@Composable
fun CutProjectsScreen(onOpen: (Long) -> Unit, onNew: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = context.app.cutProjects
    var projects by remember { mutableStateOf<List<CutProject>?>(null) }
    var reload by remember { mutableStateOf(0) }
    var renaming by remember { mutableStateOf<CutProject?>(null) }
    var deleting by remember { mutableStateOf<CutProject?>(null) }

    // 편집 화면에서 돌아올 때마다 다시 읽는다.
    LifecycleResumeEffect(Unit) {
        reload++
        onPauseOrDispose { }
    }
    LaunchedEffect(reload) { projects = withContext(Dispatchers.IO) { store.list() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("동영상 편집") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") } },
            )
        },
        floatingActionButton = {
            if (!projects.isNullOrEmpty()) {
                ExtendedFloatingActionButton(onClick = onNew, icon = { Icon(Icons.Filled.Add, contentDescription = null) }, text = { Text("새로 편집") })
            }
        },
    ) { padding ->
        val list = projects
        when {
            list == null -> Unit
            list.isEmpty() -> Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(AppIcons.Cut, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                Text("아직 저장한 편집이 없어요", style = MaterialTheme.typography.titleMedium)
                Text(
                    "편집을 시작하면 바꿀 때마다 저절로 저장돼요. 나중에 여기서 골라 이어서 고칠 수 있어요.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onNew) { Text("새로 편집 시작") }
            }
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text(
                        "편집 ${list.size}개 · 눌러서 이어서 편집해요. 편집은 저절로 저장되고, 만든 동영상과는 따로 남아요.",
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(list, key = { it.id }) { p ->
                    ProjectCard(p, onOpen = { onOpen(p.id) }, onRename = { renaming = p }, onDelete = { deleting = p })
                }
                item { Box(Modifier.padding(bottom = 88.dp)) }
            }
        }
    }

    renaming?.let { p ->
        var text by remember(p.id) { mutableStateOf(p.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("편집 이름 바꾸기") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it.take(60) }, singleLine = true, label = { Text("이름") }) },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    store.save(p.copy(title = text.trim()))
                    renaming = null
                    reload++
                }) { Text("바꾸기") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("취소") } },
        )
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("편집을 지울까요?") },
            text = { Text("‘${p.title}’ 편집 내용만 지워요. 원본 동영상과 이미 만든 동영상은 그대로 남아요.") },
            confirmButton = {
                TextButton(onClick = {
                    store.delete(p.id)
                    deleting = null
                    reload++
                }) { Text("지우기") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("취소") } },
        )
    }
}

@Composable
private fun ProjectCard(p: CutProject, onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val first = p.clips.firstOrNull()
    val image by produceState<Bitmap?>(null, p.id, first) {
        val source = first?.let { p.sources.getOrNull(it.source) } ?: return@produceState
        value = withContext(Dispatchers.IO) { FrameReader.open(context, Uri.parse(source.uri))?.use { it.scaled(first.startMs, 160, 90) } }
    }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable(onClick = onOpen)) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 96.dp, height = 54.dp).background(Color.Black), contentAlignment = Alignment.Center) {
                image?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(p.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "고친 때 " + SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA).format(Date(p.updatedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "더 보기") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("이어서 편집") }, onClick = { menu = false; onOpen() })
                    DropdownMenuItem(text = { Text("이름 바꾸기") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("지우기") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}
