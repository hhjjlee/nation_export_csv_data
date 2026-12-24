package com.subtitlemaker.app.ui.play

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.subtitlemaker.app.app
import com.subtitlemaker.app.convert.ConvertText
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.source
import com.subtitlemaker.app.play.LibrarySort
import com.subtitlemaker.app.play.LibraryVideo
import com.subtitlemaker.app.play.MediaLibrary
import com.subtitlemaker.app.play.PlayItem
import com.subtitlemaker.app.play.PlayPrefs
import com.subtitlemaker.app.play.PlaySession
import com.subtitlemaker.app.play.ResumePlan
import com.subtitlemaker.app.play.SubtitleMatch
import com.subtitlemaker.app.play.VideoLibrary
import com.subtitlemaker.app.share.JobStarter
import com.subtitlemaker.app.share.UriAccess
import com.subtitlemaker.app.ui.player.playerClock

/** 자막 작업이 끝난 동영상을 모아 보여 주는 묶음 이름(기기 폴더가 아니다). */
private const val JOB_FOLDER = "자막 만든 동영상"

/**
 * 플레이어 첫 화면: 기기에 있는 동영상을 폴더별로 보여 주고, 누르면 그 목록을 이어서 튼다.
 * 자막 작업이 끝난 동영상은 권한이 없어도 "자막 만든 동영상" 묶음에 나온다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayLibraryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val prefs = remember { PlayPrefs(context) }
    var granted by remember { mutableStateOf(MediaLibrary.granted(context)) }
    var reload by remember { mutableIntStateOf(0) }
    var book by remember { mutableStateOf(prefs.book()) }
    // 설정에서 권한을 바꾸고 돌아오거나 플레이어에서 돌아오면 다시 읽는다.
    LifecycleResumeEffect(Unit) {
        granted = MediaLibrary.granted(context)
        book = prefs.book()
        reload++
        onPauseOrDispose {}
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        reload++
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        uris.forEach { UriAccess.keep(context, it) }
        PlaySession.open(uris.map { PlayItem(it, JobStarter.queryDisplayName(context, it) ?: "동영상") })
    }

    val device by produceState(emptyList<LibraryVideo>(), granted, reload) { value = if (granted) MediaLibrary.load(context) else emptyList() }
    val jobs by app.store.observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val outputs by app.outputs.all.collectAsStateWithLifecycle()
    // 자막 작업이 끝난 동영상(앱이 가진 사본이나 원본). 주소 → 작업 번호.
    val jobVideos = remember(jobs, outputs) {
        jobs.filter { it.stage == Stage.DONE }.map { j ->
            LibraryVideo(j.source(outputs[j.id]).uri.toString(), j.displayName, JOB_FOLDER, j.durationMs, 0, j.createdAt) to j.id
        }.distinctBy { it.first.uri }
    }
    val jobIds = remember(jobVideos) { jobVideos.associate { it.first.uri to it.second } }
    val all = remember(device, jobVideos) { device + jobVideos.map { it.first } }

    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var sort by remember { mutableStateOf(prefs.sort) }
    // 기기 동영상을 못 읽는 동안에는 자막 만든 동영상만 보인다.
    val shown = remember(all, folder, query, sort) { VideoLibrary.shown(all, folder, query, sort) }
    val folders = remember(all) { VideoLibrary.folders(all) }

    fun play(list: List<LibraryVideo>, at: Int) {
        PlaySession.open(list.map { PlayItem(Uri.parse(it.uri), it.name, jobIds[it.uri]) }, at)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("플레이어") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "뒤로") } },
                actions = {
                    TextButton(onClick = { pick.launch(arrayOf("video/*")) }) { Text("파일 열기") }
                    IconButton(onClick = { reload++ }) { Icon(Icons.Filled.Refresh, contentDescription = "목록 새로 읽기") }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!granted) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("기기에 있는 동영상을 모두 보려면 동영상 읽기 권한이 필요해요.", style = MaterialTheme.typography.bodyMedium)
                            Text("허용하지 않아도 '파일 열기'로 고르거나, 자막을 만든 동영상은 볼 수 있어요.", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { ask.launch(MediaLibrary.permission) }) { Text("권한 허용") }
                                OutlinedButton(onClick = { pick.launch(arrayOf("video/*")) }) { Text("파일 열기") }
                            }
                        }
                    }
                }
            }
            // 가장 최근에 보다 만 동영상.
            val recent = book.marks.entries.sortedByDescending { it.value.at }
                .firstNotNullOfOrNull { (uri, mark) -> all.firstOrNull { it.uri == uri }?.takeIf { ResumePlan.startAt(mark) != null }?.let { it to mark } }
            if (recent != null && query.isBlank()) {
                item {
                    Card(onClick = { play(listOf(recent.first), 0) }) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null)
                            Column(Modifier.weight(1f)) {
                                Text("이어 보기 · ${playerClock(recent.second.positionMs)}부터", style = MaterialTheme.typography.labelLarge)
                                Text(recent.first.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("이름으로 찾기") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = folder == null, onClick = { folder = null }, label = { Text("전체 ${all.size}") })
                    folders.forEach { f ->
                        FilterChip(selected = folder == f.name, onClick = { folder = f.name }, label = { Text("${f.name} ${f.count}") })
                    }
                }
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    LibrarySort.entries.forEach { s ->
                        FilterChip(selected = sort == s, onClick = { sort = s; prefs.sort = s }, label = { Text(s.label) })
                    }
                    if (shown.isNotEmpty()) TextButton(onClick = { play(shown, 0) }) { Text("모두 이어서 재생") }
                }
            }
            if (shown.isEmpty()) {
                item {
                    Text(
                        when {
                            query.isNotBlank() -> "'${query.trim()}'이(가) 들어간 동영상이 없어요."
                            granted -> "동영상이 없어요."
                            else -> "아직 볼 동영상이 없어요. 권한을 허용하거나 '파일 열기'로 골라 주세요."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            itemsIndexed(shown, key = { _, v -> v.folder + "|" + v.uri }) { i, video ->
                val hasSubtitles = video.uri in jobIds || SubtitleMatch.find(video.uri, video.name, jobs)?.stage == Stage.DONE
                VideoRow(video, book.fraction(video.uri), hasSubtitles) { play(shown, i) }
            }
        }
    }
}

@Composable
private fun VideoRow(video: LibraryVideo, watched: Float?, hasSubtitles: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(null, video.uri) { value = MediaLibrary.thumbnail(context, video.uri) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(128.dp).height(72.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
            thumb?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (video.durationMs > 0) {
                Text(
                    playerClock(video.durationMs),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
            if (watched != null) {
                LinearProgressIndicator(progress = { watched }, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp))
            }
        }
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(video.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val about = listOfNotNull(video.folder, if (video.sizeBytes > 0) ConvertText.bytes(video.sizeBytes) else null).joinToString(" · ")
            Text(about, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (hasSubtitles) {
                Text(
                    "자막 있음",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
    }
}
