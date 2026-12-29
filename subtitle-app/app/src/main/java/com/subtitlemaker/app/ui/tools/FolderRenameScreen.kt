@file:OptIn(ExperimentalMaterial3Api::class)

package com.subtitlemaker.app.ui.tools

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.convert.FolderFiles
import com.subtitlemaker.app.cut.CutSorter
import com.subtitlemaker.app.export.BatchRename
import com.subtitlemaker.app.export.RenameRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Show(val label: String) { VIDEO("동영상"), SUBTITLE("자막"), ALL("모든 파일") }

/** 휴대폰 폴더 하나를 골라 그 안 파일 이름을 한꺼번에 바꾼다(미리 보기·되돌리기). */
@Composable
fun FolderRenameScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var tree by rememberSaveable { mutableStateOf<String?>(null) }
    var files by remember { mutableStateOf<List<FolderFiles.Entry>>(emptyList()) }
    var show by rememberSaveable { mutableStateOf(Show.VIDEO) }
    var unchecked by remember { mutableStateOf(setOf<Uri>()) }
    var newBase by rememberSaveable { mutableStateOf("") }
    var find by rememberSaveable { mutableStateOf("") }
    var replace by rememberSaveable { mutableStateOf("") }
    var prefix by rememberSaveable { mutableStateOf("") }
    var suffix by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf<Float?>(null) }
    var undo by remember { mutableStateOf<List<Pair<FolderFiles.Entry, String>>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }

    suspend fun reload() {
        val t = tree?.let(Uri::parse) ?: return
        files = try {
            withContext(Dispatchers.IO) { FolderFiles.list(context, t) }.sortedWith(compareBy(CutSorter.natural) { it.name })
        } catch (e: Exception) {
            message = "폴더를 읽지 못했어요: ${e.message}"
            emptyList()
        }
    }
    LaunchedEffect(tree) { reload() }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); message = null }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            unchecked = emptySet()
            undo = emptyList()
            tree = uri.toString()
        }
    }

    val visible = files.filter {
        when (show) {
            Show.VIDEO -> FolderFiles.isVideo(it)
            Show.SUBTITLE -> FolderFiles.isSubtitle(it)
            Show.ALL -> true
        }
    }
    val targets = visible.filter { it.uri !in unchecked && it.canRename }
    val rule = RenameRule(prefix = prefix, suffix = suffix, find = find, replace = replace, newBase = newBase)
    val targetUris = targets.map { it.uri }.toSet()
    val preview = remember(targets, rule, files) {
        BatchRename.apply(targets.map { it.name }, rule, taken = files.filter { it.uri !in targetUris }.map { it.name }.toSet())
    }
    val newNames = targets.map { it.uri }.zip(preview).toMap()
    val changed = targets.count { newNames[it.uri] != it.name }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("폴더 파일 이름 바꾸기") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("휴대폰의 폴더를 하나 고르면 그 안 파일들의 이름을 한꺼번에 바꿔요. 번호는 이름 순서(1, 2, 10 순)로 붙어요.", style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { pick.launch(null) }) { Text(if (tree == null) "폴더 고르기" else "다른 폴더 고르기") }
                    if (tree != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Show.entries.forEach { s -> FilterChip(selected = show == s, onClick = { show = s }, label = { Text(s.label) }) }
                        }
                        OutlinedTextField(newBase, { newBase = it }, label = { Text("새 이름 (뒤에 _01, _02 … 번호)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(find, { find = it }, label = { Text("찾을 글자") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(replace, { replace = it }, label = { Text("바꿀 글자") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(prefix, { prefix = it }, label = { Text("앞에 붙이기") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(suffix, { suffix = it }, label = { Text("뒤에 붙이기") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        Text("확장자(.mp4 등)는 그대로 둬요. 폴더에 같은 이름이 있으면 \" (2)\"를 붙여요.", style = MaterialTheme.typography.bodySmall)
                        busy?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(enabled = busy == null && !rule.isEmpty && changed > 0, onClick = {
                                val plan = targets.map { it to (newNames[it.uri] ?: it.name) }
                                scope.launch {
                                    busy = 0f
                                    val out = withContext(Dispatchers.IO) { FolderFiles.rename(context, plan) { busy = it } }
                                    busy = null
                                    undo = out.done
                                    message = "${out.done.size}개 이름을 바꿨어요." + if (out.failures.isNotEmpty()) " 못 바꾼 것 ${out.failures.size}개: ${out.failures.first()}" else ""
                                    unchecked = emptySet()
                                    reload()
                                }
                            }) { Text("바꾸기 ($changed)") }
                            if (undo.isNotEmpty()) TextButton(enabled = busy == null, onClick = {
                                val plan = undo.map { (e, old) -> e to old }
                                scope.launch {
                                    busy = 0f
                                    val out = withContext(Dispatchers.IO) { FolderFiles.rename(context, plan) { busy = it } }
                                    busy = null
                                    undo = emptyList()
                                    message = "${out.done.size}개를 원래 이름으로 되돌렸어요."
                                    reload()
                                }
                            }) { Text("되돌리기") }
                            Text("${targets.size}/${visible.size}개 고름", style = MaterialTheme.typography.labelMedium)
                        }
                        if (visible.isEmpty()) Text("이 폴더에 ${show.label} 파일이 없어요.", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            items(visible, key = { it.uri.toString() }) { f ->
                val on = f.uri !in unchecked
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = on, onCheckedChange = { unchecked = if (on) unchecked + f.uri else unchecked - f.uri }, enabled = f.canRename)
                    Column(Modifier.weight(1f)) {
                        val n = newNames[f.uri]
                        Text(f.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        when {
                            !f.canRename -> Text("이름을 바꿀 수 없는 파일", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            n != null && n != f.name -> Text("→ $n", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
