@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.subtitlemaker.app.ui.tools

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.subtitlemaker.app.app
import com.subtitlemaker.app.convert.AudioFormat
import com.subtitlemaker.app.convert.ConvertKind
import com.subtitlemaker.app.convert.ConvertNotifications
import com.subtitlemaker.app.convert.ConvertQueue
import com.subtitlemaker.app.convert.ConvertTask
import com.subtitlemaker.app.convert.SubtitleFiles
import com.subtitlemaker.app.convert.SubtitleFormat
import com.subtitlemaker.app.convert.VideoContainer
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 첫 화면 🧰 도구: 동영상 형식 바꾸기·소리만 꺼내기·선명하게 키우기(대기열에서 차례로, 앱을 닫아도 계속),
 * 자막 파일 형식 바꾸기(바로), 폴더 파일 이름 바꾸기, 작업 목록 이름 바꾸기 바로가기.
 */
@Composable
fun ToolsScreen(onBack: () -> Unit, onOpenJobRename: () -> Unit, onOpenFolderRename: () -> Unit) {
    val context = LocalContext.current
    val queue = context.app.converts
    val tasks by queue.tasks.collectAsStateWithLifecycle()
    val progress by queue.progress.collectAsStateWithLifecycle()
    val detail by queue.detail.collectAsStateWithLifecycle()
    val parallel by queue.parallel.collectAsStateWithLifecycle()
    val results by queue.results.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { queue.events.collect { snackbar.showSnackbar(it) } }

    var container by rememberSaveable { mutableStateOf(VideoContainer.MP4) }
    var fast by rememberSaveable { mutableStateOf(true) }
    var audio by rememberSaveable { mutableStateOf(AudioFormat.MP3) }
    var upscale by rememberSaveable { mutableStateOf(1080) }
    var subFormat by rememberSaveable { mutableStateOf(SubtitleFormat.SRT) }
    var pendingKind by rememberSaveable { mutableStateOf(ConvertKind.VIDEO) }
    var subtitleText by remember { mutableStateOf<String?>(null) }
    var subtitleName by remember { mutableStateOf("") }

    fun keep(uri: Uri) = runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }

    val pickVideos = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val list = uris.map { uri ->
            keep(uri)
            val name = ConvertQueue.displayName(context, uri)
            when (pendingKind) {
                ConvertKind.AUDIO -> ConvertTask(ConvertQueue.newId(), ConvertKind.AUDIO, uri.toString(), name, audio = audio, fast = fast)
                ConvertKind.UPSCALE -> ConvertTask(ConvertQueue.newId(), ConvertKind.UPSCALE, uri.toString(), name, container = VideoContainer.MP4, fast = true, upscale = upscale)
                else -> ConvertTask(ConvertQueue.newId(), ConvertKind.VIDEO, uri.toString(), name, container = container, fast = fast)
            }
        }
        queue.enqueueAll(list)
        scope.launch { snackbar.showSnackbar("${list.size}개를 맡겼어요. 앱을 닫아도 차례로 만들어요.") }
    }

    val saveSubtitle = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val text = subtitleText ?: return@rememberLauncherForActivityResult
        subtitleText = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) } != null }.getOrDefault(false)
            }
            snackbar.showSnackbar(if (ok) "$subtitleName 으로 저장했어요." else "저장하지 못했어요.")
        }
    }
    val pickSubtitle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val name = ConvertQueue.displayName(context, uri)
            val converted = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
                    val segments = SubtitleFiles.parse(decodeSubtitleBytes(bytes))
                    if (segments.isEmpty()) null else SubtitleFiles.write(segments, subFormat) to segments.size
                }.getOrNull()
            }
            if (converted == null) {
                snackbar.showSnackbar("자막을 읽지 못했어요. SRT·VTT·ASS·SMI 파일인지 확인해 주세요.")
                return@launch
            }
            subtitleText = converted.first
            subtitleName = SubtitleFiles.renamed(name, subFormat)
            snackbar.showSnackbar("자막 ${converted.second}줄을 읽었어요. 저장할 곳을 골라 주세요.")
            saveSubtitle.launch(subtitleName)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("도구") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            run {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("변환 대기열", style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("함께 변환할 수", style = MaterialTheme.typography.bodySmall)
                            Chips((1..com.subtitlemaker.app.convert.ConvertPlan.MAX).toList(), parallel, { "${it}개" }) { queue.setParallel(it) }
                        }
                        if (parallel > 1) {
                            Text(
                                "여러 개를 함께 하면 하나하나는 느려지고 휴대폰이 뜨거워질 수 있어요. 하드웨어 인코더가 모자라면 일부는 소프트웨어로 넘어가요(4K는 1~2개 추천).",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        tasks.forEach { t ->
                            val p = progress[t.id]
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(ConvertNotifications.title(t), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (p != null) ConvertProgressLines(p, detail[t.id])
                                    else Text("기다리는 중", style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(onClick = { queue.cancel(t.id) }) { Text("취소") }
                            }
                        }
                        results.take(5).forEach { r ->
                            Text(ConvertNotifications.message(r), style = MaterialTheme.typography.bodySmall,
                                color = if (r.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        }
                        if (results.isNotEmpty()) TextButton(onClick = queue::clearResults) { Text("결과 지우기") }
                    }
                }
            }

            ToolCard("동영상 형식 바꾸기", "WMV·AVI·MKV 등을 어디서나 재생되는 MP4(또는 다른 형식)로 바꿔 갤러리 Movies/SubtitleApp에 저장해요.") {
                Chips(VideoContainer.entries, container, { it.label }) { container = it }
                FastSwitch(fast) { fast = it }
                Button(onClick = { pendingKind = ConvertKind.VIDEO; pickVideos.launch(arrayOf("video/*", "application/octet-stream")) }) { Text("동영상 고르기") }
            }
            ToolCard("소리만 꺼내기", "동영상의 소리를 음악 폴더 Music/SubtitleApp에 저장해요.") {
                Chips(AudioFormat.entries, audio, { it.label }) { audio = it }
                Button(onClick = { pendingKind = ConvertKind.AUDIO; pickVideos.launch(arrayOf("video/*", "audio/*", "application/octet-stream")) }) { Text("동영상 고르기") }
            }
            ToolCard(
                "선명하게 키우기 (업스케일)",
                "작은 동영상을 Lanczos로 키우고 윤곽을 살짝 또렷하게 해요(AI 복원은 아니에요). 4K는 휴대폰에 따라 안 되거나 아주 오래 걸릴 수 있어요. MP4로 저장해요.",
            ) {
                Chips(listOf(1080, 1440, 2160), upscale, { if (it == 2160) "4K (2160p)" else "${it}p" }) { upscale = it }
                Button(onClick = { pendingKind = ConvertKind.UPSCALE; pickVideos.launch(arrayOf("video/*", "application/octet-stream")) }) { Text("동영상 고르기") }
            }
            ToolCard("자막 형식 바꾸기", "SRT·VTT·ASS·SMI 자막 파일을 다른 형식으로 바꿔 저장해요(시간·글은 그대로, 글꼴·색 꾸밈은 빠져요).") {
                Chips(SubtitleFormat.entries, subFormat, { it.label }) { subFormat = it }
                Button(onClick = { pickSubtitle.launch(arrayOf("*/*")) }) { Text("자막 파일 고르기") }
            }
            ToolCard("파일 이름 한꺼번에 바꾸기", "휴대폰 폴더의 동영상·자막 이름을 한꺼번에 바꾸거나, 앱 작업 목록의 이름을 바꿔요.") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenFolderRename) { Text("휴대폰 폴더 파일") }
                    OutlinedButton(onClick = onOpenJobRename) { Text("작업 목록 이름") }
                }
                Text("동영상 편집 결과물은 편집기의 '저장' 창에서 파일 이름을 정할 수 있어요.", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "변환은 앱 안의 FFmpeg로 휴대폰에서 해요(인터넷·요금 없음). 하드웨어 인코더가 안 되면 자동으로 다른 방법으로 다시 해요.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** UTF-8로 읽고, 깨지면 한국 자막에 흔한 CP949(EUC-KR)로 읽는다. */
internal fun decodeSubtitleBytes(bytes: ByteArray): String {
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, Charsets.UTF_16LE).removePrefix("\uFEFF")
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, Charsets.UTF_16BE).removePrefix("\uFEFF")
    return try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        String(bytes, runCatching { Charset.forName("MS949") }.getOrDefault(Charsets.ISO_8859_1))
    }
}

@Composable
private fun ToolCard(title: String, description: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(description, style = MaterialTheme.typography.bodySmall)
            content()
        }
    }
}

@Composable
private fun <T> Chips(items: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { FilterChip(selected = it == selected, onClick = { onSelect(it) }, label = { Text(label(it)) }) }
    }
}

@Composable
private fun FastSwitch(fast: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("빠르게 (되면 다시 압축하지 않기)", style = MaterialTheme.typography.bodyMedium)
            Text("화질 그대로, 몇 초~몇 분. 끄면 늘 다시 압축해요(오래 걸리지만 어디서나 잘 열려요).", style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = fast, onCheckedChange = onChange)
    }
}
