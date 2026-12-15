@file:OptIn(ExperimentalMaterial3Api::class)

package com.photorenamer.app.ui.gallery

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.photorenamer.app.app
import com.photorenamer.app.media.Photo
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.ui.Thumbnail
import kotlinx.coroutines.launch

@Composable
fun GalleryScreen(
    renamed: Boolean,
    onRenamedHandled: () -> Unit,
    onPreview: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.app
    val vm: GalleryViewModel = viewModel { GalleryViewModel(app.media, app.settings) }
    val state by vm.state.collectAsStateWithLifecycle()
    val engine by vm.engine.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var access by remember { mutableStateOf(photoAccess(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var needKey by remember { mutableStateOf<Engine?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked = true
        access = photoAccess(context)
        if (access != PhotoAccess.NONE) vm.refresh()
    }
    // 화면에 돌아올 때마다(이름을 바꾼 뒤, 시스템 설정에서 권한을 바꾼 뒤) 다시 읽는다.
    LifecycleResumeEffect(Unit) {
        access = photoAccess(context)
        if (access != PhotoAccess.NONE) vm.refresh()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        if (access == PhotoAccess.NONE && !asked) permissionLauncher.launch(photoPermissions())
    }
    LaunchedEffect(renamed) {
        if (renamed) {
            vm.clearSelection()
            onRenamedHandled()
        }
    }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.message.value = null
        }
    }

    GalleryContent(
        state = state,
        engine = engine,
        access = access,
        snackbar = snackbar,
        onToggle = vm::toggle,
        onShowAlbum = vm::showAlbum,
        onClearSelection = vm::clearSelection,
        onName = {
            scope.launch {
                when (val prepared = vm.prepare()) {
                    Prepared.Empty -> {}
                    is Prepared.NeedKey -> needKey = prepared.engine
                    is Prepared.Ready -> {
                        app.previewSession = prepared.session
                        onPreview()
                    }
                }
            }
        },
        onRequestAccess = { permissionLauncher.launch(photoPermissions()) },
        onOpenAppSettings = { openAppSettings(context) },
        onOpenHistory = onOpenHistory,
        onOpenSettings = onOpenSettings,
    )

    needKey?.let { e ->
        AlertDialog(
            onDismissRequest = { needKey = null },
            title = { Text("API 키가 필요해요") },
            text = { Text("제목을 지으려면 설정에 ${e.label} API 키를 넣어야 해요.") },
            confirmButton = {
                TextButton(onClick = { needKey = null; onOpenSettings() }) { Text("설정 열기") }
            },
            dismissButton = { TextButton(onClick = { needKey = null }) { Text("닫기") } },
        )
    }
}

@Composable
fun GalleryContent(
    state: GalleryState,
    engine: Engine,
    access: PhotoAccess,
    snackbar: SnackbarHostState,
    onToggle: (String) -> Unit,
    onShowAlbum: (String?) -> Unit,
    onClearSelection: () -> Unit,
    onName: () -> Unit,
    onRequestAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("사진 이름 정리") },
                actions = {
                    TextButton(onClick = onOpenHistory) { Text("기록") }
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, contentDescription = "설정") }
                },
            )
        },
        bottomBar = {
            if (access != PhotoAccess.NONE && state.selected.isNotEmpty()) {
                SelectionBar(state.selected.size, engine, onClearSelection, onName)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (access == PhotoAccess.PARTIAL) PartialBanner(onRequestAccess)
            if (access != PhotoAccess.NONE && state.albums.size > 1) AlbumRow(state, onShowAlbum)
            when {
                access == PhotoAccess.NONE -> AccessNeeded(onRequestAccess, onOpenAppSettings)
                state.loading && state.photos.isEmpty() -> Centered { CircularProgressIndicator() }
                state.visible.isEmpty() -> Centered {
                    Text(
                        if (access == PhotoAccess.PARTIAL) "허용한 사진이 없어요." else "사진이 없어요.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(state.visible, key = { it.uri }) { photo ->
                        PhotoCell(photo, selected = photo.uri in state.selected, onToggle = { onToggle(photo.uri) })
                    }
                }
            }
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun AlbumRow(state: GalleryState, onShowAlbum: (String?) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "") {
            FilterChip(selected = state.album == null, onClick = { onShowAlbum(null) }, label = { Text("전체 ${state.photos.size}") })
        }
        items(state.albums, key = { it.folderKey }) { album ->
            FilterChip(
                selected = state.album == album.folderKey,
                onClick = { onShowAlbum(album.folderKey) },
                label = { Text("${album.name} ${album.count}") },
            )
        }
    }
}

@Composable
private fun PhotoCell(photo: Photo, selected: Boolean, onToggle: () -> Unit) {
    Column(Modifier.toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggle() })) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp))) {
            Thumbnail(photo.uri, Modifier.fillMaxSize())
            if (selected) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)))
                Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "선택됨",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape),
                )
            }
        }
        // 가운데를 줄여서 확장자가 보이게 한다.
        Text(
            photo.name,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp),
        )
    }
}

@Composable
private fun SelectionBar(count: Int, engine: Engine, onClear: () -> Unit, onName: () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${count}장 선택됨", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onClear) { Text("선택 해제") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onName) { Text("이름 짓기") }
            }
            Text(
                "고른 사진을 작게 줄여 ${engine.label}(${engine.company})에 보내 제목을 지어요.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PartialBanner(onPickMore: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "허용한 사진만 보여요.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onPickMore) { Text("사진 더 허용") }
        }
    }
}

@Composable
private fun AccessNeeded(onRequestAccess: () -> Unit, onOpenAppSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("사진 접근 권한이 필요해요", style = MaterialTheme.typography.titleMedium)
        Text(
            "갤러리의 사진을 보여 주고, 고른 사진의 이름만 바꿔요. 사진을 지우거나 옮기지 않아요.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onRequestAccess) { Text("사진 접근 허용") }
        TextButton(onClick = onOpenAppSettings) { Text("허용 창이 뜨지 않으면 앱 설정 열기") }
    }
}
