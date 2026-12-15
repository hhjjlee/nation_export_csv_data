@file:OptIn(ExperimentalMaterial3Api::class)

package com.photorenamer.app.ui.gallery

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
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
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

/** 여러 장을 한 번에 고르는 동작들. */
class SelectionActions(
    /** 지금 보이는 사진을 모두 고르거나 푼다. */
    val onToggleAll: () -> Unit,
    /** 한 묶음(같은 날의 사진)을 모두 고르거나 푼다. */
    val onToggleGroup: (List<String>) -> Unit,
    val onStartRange: () -> Unit,
    val onCancelRange: () -> Unit,
    /** 사진을 길게 눌러 끌기 시작했다. */
    val onDragStart: (String) -> Unit,
    /** 끌고 있는 손가락이 이 사진 위에 있다. */
    val onDragTo: (String) -> Unit,
    val onDragEnd: () -> Unit,
)

/** 사진 격자를 테스트에서 찾기 위한 이름표. */
const val PHOTO_GRID_TAG = "photo-grid"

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
    // 날짜 묶음의 "오늘·어제"를 정하는 날. 화면에 돌아올 때마다 다시 본다.
    var today by remember { mutableStateOf(LocalDate.now()) }
    val select = remember(vm) {
        SelectionActions(vm::toggleAll, vm::toggleGroup, vm::startRange, vm::cancelRange, vm::dragStart, vm::dragTo, vm::dragEnd)
    }
    BackHandler(enabled = state.range != null) { vm.cancelRange() }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked = true
        access = photoAccess(context)
        if (access != PhotoAccess.NONE) vm.refresh()
    }
    // 화면에 돌아올 때마다(이름을 바꾼 뒤, 시스템 설정에서 권한을 바꾼 뒤) 다시 읽는다.
    LifecycleResumeEffect(Unit) {
        access = photoAccess(context)
        today = LocalDate.now()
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
        onTap = vm::tap,
        select = select,
        today = today,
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
    /** 사진 한 장을 눌렀다. 한 장을 고르거나 풀고, 범위 선택 중이면 시작·끝 사진이 된다. */
    onTap: (String) -> Unit,
    select: SelectionActions,
    onShowAlbum: (String?) -> Unit,
    onClearSelection: () -> Unit,
    onName: () -> Unit,
    onRequestAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
    gridState: LazyGridState = rememberLazyGridState(),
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
            if (access != PhotoAccess.NONE && (state.range != null || state.visible.isNotEmpty())) SelectTools(state, select)
            when {
                access == PhotoAccess.NONE -> AccessNeeded(onRequestAccess, onOpenAppSettings)
                state.loading && state.photos.isEmpty() -> Centered { CircularProgressIndicator() }
                state.visible.isEmpty() -> Centered {
                    Text(
                        if (access == PhotoAccess.PARTIAL) "허용한 사진이 없어요." else "사진이 없어요.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> PhotoGrid(state, onTap, select, zone, today, gridState)
            }
        }
    }
}

private const val DAY = "day"
private const val PHOTO = "photo"

/** 날짜별로 묶은 사진 격자. 사진을 길게 눌러 끌면 지나간 사진이 모두 골라진다. */
@Composable
private fun PhotoGrid(
    state: GalleryState,
    onTap: (String) -> Unit,
    select: SelectionActions,
    zone: ZoneId,
    today: LocalDate,
    gridState: LazyGridState,
) {
    val sections = remember(state.visible, zone) { daySections(state.visible, zone) }
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = 104.dp),
        // 좌우 여백은 격자 밖에 둔다. 그래야 손가락 위치와 칸의 위치를 같은 기준으로 견줄 수 있다.
        contentPadding = PaddingValues(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp).testTag(PHOTO_GRID_TAG).then(rememberDragSelect(gridState, select)),
    ) {
        sections.forEach { section ->
            item(key = "day:${section.photos.first().uri}", span = { GridItemSpan(maxLineSpan) }, contentType = DAY) {
                val uris = remember(section) { section.photos.map { it.uri } }
                DayHeader(dayLabel(section.date, today), uris.size, state.isGroupSelected(uris)) { select.onToggleGroup(uris) }
            }
            items(section.photos, key = { it.uri }, contentType = { PHOTO }) { photo ->
                PhotoCell(
                    photo,
                    selected = photo.uri in state.selected,
                    rangeStart = photo.uri == state.range?.start,
                    onTap = { onTap(photo.uri) },
                )
            }
        }
    }
}

/** 손가락 위치([at], 격자 기준)에 있는 사진의 주소. 사진이 아닌 곳이면 null. */
private fun LazyGridState.photoAt(at: Offset): String? {
    // 칸의 세로 위치는 위쪽 안여백을 뺀 값이라, 그만큼 더해서 견준다.
    val top = -layoutInfo.viewportStartOffset
    return layoutInfo.visibleItemsInfo.firstOrNull { item ->
        item.contentType == PHOTO &&
            at.x >= item.offset.x && at.x < item.offset.x + item.size.width &&
            at.y >= item.offset.y + top && at.y < item.offset.y + top + item.size.height
    }?.key as? String
}

/**
 * 길게 눌러 끌어서 고르기.
 * 길게 누른 뒤에는 손을 뗄 때까지 모든 움직임을 격자가 먼저 받아서, 목록이 손가락을 따라 밀리거나
 * 손을 뗄 때 그 칸이 "한 번 누른 것"으로 처리되어 선택이 풀리는 일을 막는다.
 */
@Composable
private fun rememberDragSelect(grid: LazyGridState, select: SelectionActions): Modifier {
    val actions by rememberUpdatedState(select)
    val haptics = LocalHapticFeedback.current
    val edge = with(LocalDensity.current) { 72.dp.toPx() }
    val maxStep = with(LocalDensity.current) { 14.dp.toPx() }
    // 끌고 있는 손가락의 위치. 끌고 있지 않으면 null.
    var finger by remember { mutableStateOf<Offset?>(null) }
    // 화면을 한 번 그릴 때마다 목록을 움직일 거리. 0이면 움직이지 않는다.
    var step by remember { mutableFloatStateOf(0f) }

    val scrolling = step != 0f
    LaunchedEffect(scrolling) {
        if (!scrolling) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            grid.scrollBy(step)
            // 손가락은 그대로여도 그 아래의 사진이 바뀐다.
            finger?.let { at -> grid.photoAt(at)?.let(actions.onDragTo) }
        }
    }

    return Modifier.pointerInput(grid, edge, maxStep) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            val first = grid.photoAt(press.position) ?: return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            actions.onDragStart(first)
            finger = press.position
            // 맨 아래 줄을 길게 누르기만 했는데 목록이 움직이지 않도록, 손가락이 실제로 움직인 뒤부터 따라 움직인다.
            var moved = false
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (!change.pressed) break
                    val at = change.position
                    if (!moved && (at - press.position).getDistance() > viewConfiguration.touchSlop) moved = true
                    finger = at
                    step = if (moved) edgeScrollStep(at.y, size.height, edge, maxStep) else 0f
                    grid.photoAt(at)?.let(actions.onDragTo)
                }
            } finally {
                finger = null
                step = 0f
                actions.onDragEnd()
            }
        }
    }
}

/** 격자 위의 한 줄: [전체 선택] [범위 선택]. 범위 선택 중에는 다음에 할 일을 알려 준다. */
@Composable
private fun SelectTools(state: GalleryState, select: SelectionActions) {
    val range = state.range
    if (range != null) {
        Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (range.start == null) "범위 선택: 시작 사진을 누르세요." else "범위 선택: 끝 사진을 누르세요.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = select.onCancelRange) { Text("취소") }
            }
        }
        return
    }
    val allSelected = remember(state.visible, state.selected) { state.isGroupSelected(state.visible.map { it.uri }) }
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = select.onToggleAll) { Text(if (allSelected) "전체 해제" else "전체 선택") }
        TextButton(onClick = select.onStartRange) { Text("범위 선택") }
        Text(
            "길게 눌러 끌면 여러 장",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 날짜 묶음의 제목. 누르면 그날 사진을 모두 고르거나 푼다. */
@Composable
private fun DayHeader(label: String, count: Int, allSelected: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = if (allSelected) "이 날 사진 선택 해제" else "이 날 사진 모두 선택",
                onClick = onToggle,
            )
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text(
            "${count}장",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        Text(
            if (allSelected) "이 날 해제" else "이 날 선택",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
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
private fun PhotoCell(photo: Photo, selected: Boolean, rangeStart: Boolean, onTap: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val mark = if (rangeStart) Modifier.border(3.dp, MaterialTheme.colorScheme.tertiary, shape) else Modifier
    Column(Modifier.toggleable(value = selected, role = Role.Checkbox, onValueChange = { onTap() })) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).then(mark)) {
            Thumbnail(photo.uri, Modifier.fillMaxSize())
            if (rangeStart) {
                Text(
                    "시작",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiary,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                        .background(MaterialTheme.colorScheme.tertiary, RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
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
