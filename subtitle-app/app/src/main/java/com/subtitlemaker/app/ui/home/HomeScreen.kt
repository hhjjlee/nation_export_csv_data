@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package com.subtitlemaker.app.ui.home

import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import com.subtitlemaker.app.ui.Cleanup
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import com.subtitlemaker.app.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import com.subtitlemaker.app.ui.HomeView
import com.subtitlemaker.app.ui.JobFilter
import com.subtitlemaker.app.ui.JobListing
import com.subtitlemaker.app.ui.JobSort
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.subtitlemaker.app.app
import com.subtitlemaker.app.export.BurnInQueue
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.pipeline.JobQueue
import com.subtitlemaker.app.pipeline.displayName
import com.subtitlemaker.app.share.PickVideosFrom
import com.subtitlemaker.app.share.VideoSource
import com.subtitlemaker.app.share.VideoSourceFinder
import com.subtitlemaker.app.share.UriAccess
import com.subtitlemaker.app.ui.AppIcons
import com.subtitlemaker.app.ui.SUBTITLE_MODES

private enum class BatchExport { SRT, VIDEO }

private val SORT_LABELS = listOf(
    JobSort.NEWEST to "최신순",
    JobSort.OLDEST to "오래된 순",
    JobSort.NAME to "이름순",
    JobSort.LENGTH to "긴 영상 먼저",
    JobSort.STATUS to "상태별",
)

private val TAB_LABELS = listOf(
    JobFilter.ALL to "전체",
    JobFilter.RUNNING to "진행",
    JobFilter.DONE to "완성",
    JobFilter.FAILED to "실패",
)

private val VIEW_LABELS = listOf(
    HomeView.LIST to "목록",
    HomeView.GRID2 to "격자 2칸",
    HomeView.GRID3 to "격자 3칸",
)

private val CLEANUP_LABELS = listOf(
    Cleanup.DONE to "완성된 작업",
    Cleanup.FAILED to "실패·멈춘 작업",
    Cleanup.ALL to "모든 작업",
)

@Composable
fun HomeScreen(onOpenJob: (Long) -> Unit, onOpenSettings: () -> Unit, onOpenCutter: () -> Unit = {}, onOpenTools: () -> Unit = {}, onOpenPlayer: () -> Unit = {}, onOpenJobAt: (Long, Long) -> Unit = { id, _ -> onOpenJob(id) }) {
    val context = LocalContext.current
    val vm: HomeViewModel = viewModel { HomeViewModel(context.app) }
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val convertTasks by LocalContext.current.app.converts.tasks.collectAsStateWithLifecycle()
    val missingKey by vm.missingKey.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val burnIns by vm.burnIns.collectAsStateWithLifecycle()
    val burnProgress by vm.burnProgress.collectAsStateWithLifecycle()
    val costs by vm.costs.collectAsStateWithLifecycle()
    val outputs by vm.outputs.collectAsStateWithLifecycle()
    val counts by vm.segmentCounts.collectAsStateWithLifecycle()
    val files by vm.files.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.recheckFiles()
        vm.runPendingDeletes()
    }
    com.subtitlemaker.app.ui.OriginalDeleteEffects(vm.deleteFlow)
    com.subtitlemaker.app.ui.RenameEffects(vm.renameFlow)
    var renaming by remember { mutableStateOf(false) }
    val selectedIds by vm.selected.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val filterRaw by vm.filter.collectAsStateWithLifecycle()
    val filter = if (filterRaw == JobFilter.BURNED) JobFilter.ALL else filterRaw
    val burnedOnly by vm.burnedOnly.collectAsStateWithLifecycle()
    val hidden by vm.hidden.collectAsStateWithLifecycle()
    val undoOffer by vm.undoOffer.collectAsStateWithLifecycle()
    var sortMenu by remember { mutableStateOf(false) }
    var viewMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var cleanup by remember { mutableStateOf<Cleanup?>(null) }
    var previewId by rememberSaveable { mutableStateOf<Long?>(null) }
    val burnedIds = remember(outputs, files) {
        outputs.filter { (id, o) -> o.burnedUri != null && files[id]?.burnedExists != false }.keys
    }
    // 목록에서 지운 작업은 "되돌리기"를 기다리는 동안에도 바로 안 보인다.
    val visible = remember(jobs, hidden) { jobs.filter { it.id !in hidden } }
    val tabCounts = remember(visible) { JobListing.counts(visible) }
    val shown = remember(visible, settings.homeSort, filter, burnedIds, burnedOnly) {
        JobListing.arrange(visible, settings.homeSort, filter, burnedIds, emptyMap(), burnedOnly)
    }

    // 지운 작업은 고른 목록에서도 빠진다.
    val selected = remember(selectedIds, visible) { visible.filter { it.id in selectedIds } }
    val selecting = selected.isNotEmpty()
    val queueLimit = JobQueue.limit(settings.parallelJobs, settings.transcriber)
    val queuePos = remember(jobs, queueLimit) { JobQueue.positions(jobs, queueLimit) }
    var exportKind by remember { mutableStateOf<BatchExport?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmOriginals by remember { mutableStateOf(false) }
    var srtMode by rememberSaveable { mutableStateOf<SubtitleMode?>(null) }

    BackHandler(enabled = selecting) { vm.clearSelection() }

    // 도구 화면의 "작업 목록 이름 바꾸기": 모두 고른 채로 이름 바꾸기 창을 연다.
    val renameShortcut by HomeShortcut.rename.collectAsStateWithLifecycle()
    LaunchedEffect(renameShortcut, visible.size) {
        if (!renameShortcut || visible.isEmpty()) return@LaunchedEffect
        HomeShortcut.rename.value = false
        vm.selectAll()
        renaming = true
        vm.message.value = "작업을 모두 골랐어요. 일부만 바꾸려면 취소한 뒤 작업을 길게 눌러 고르고 ✏를 누르세요."
    }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        val m = message ?: return@LaunchedEffect
        vm.message.value = null
        snackbar.showSnackbar(m)
    }
    LaunchedEffect(undoOffer) {
        val (count, _) = undoOffer ?: return@LaunchedEffect
        snackbar.currentSnackbarData?.dismiss()
        val r = snackbar.showSnackbar(
            "목록에서 ${count}개를 지웠어요. 원본·자막 입힌 영상·저장한 SRT 파일은 그대로예요.",
            actionLabel = "되돌리기",
            duration = SnackbarDuration.Short,
        )
        if (r == SnackbarResult.ActionPerformed) vm.undoRemoval() else vm.commitPendingRemoval()
    }

    // "동영상 가져오기" 목록에서 고른 앱(파일 관리자·갤러리·기본 파일 선택기)으로 동영상을 고른다.
    val picker = rememberLauncherForActivityResult(remember { PickVideosFrom() }) { uris ->
        if (uris.isNotEmpty()) {
            // 고른 파일을 나중에도 읽을 수 있게 권한을 유지한다(차례를 기다리는 동안이나 앱을 다시 켠 뒤).
            uris.forEach { UriAccess.keep(context, it) }
            vm.startAll(uris, onOpenJob)
        }
    }
    var showSources by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf<VideoSource.OpenApp?>(null) }
    fun pickWith(source: VideoSource) {
        showSources = false
        vm.rememberSource(source.key)
        if (source is VideoSource.OpenApp) {
            guide = source
            return
        }
        val intent = VideoSourceFinder.launchIntent(context, source)
        val ok = intent != null && runCatching { picker.launch(intent) }.isSuccess
        if (!ok && source != VideoSource.System) {
            vm.message.value = "${source.label}의 고르기 화면을 열 수 없어 기본 파일 선택기를 열게요."
            val fallback = VideoSourceFinder.launchIntent(context, VideoSource.System)
            if (fallback == null || runCatching { picker.launch(fallback) }.isFailure) vm.message.value = "파일 선택기를 열 수 없어요."
        }
    }
    if (showSources) {
        VideoSourceSheet(
            lastUsed = settings.videoSource,
            pinned = settings.pinnedSources,
            addedApps = settings.addedApps,
            onPinnedChange = vm::setPinnedSources,
            onAddedChange = vm::setAddedApps,
            onDismiss = { showSources = false },
            onPick = ::pickWith,
        )
    }
    guide?.let { g ->
        OpenAppGuide(
            g,
            onOpen = {
                guide = null
                val launch = VideoSourceFinder.launchIntent(context, g)
                if (launch == null || runCatching { context.startActivity(launch) }.isFailure) vm.message.value = "${g.label}을(를) 열 수 없어요."
            },
            onDismiss = { guide = null },
        )
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val mode = srtMode
        srtMode = null
        if (tree != null && mode != null) vm.saveSrtSelected(tree, mode)
    }

    Scaffold(
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = { Text("${selected.size}개 선택") },
                    navigationIcon = {
                        IconButton(onClick = vm::clearSelection) { Icon(Icons.Filled.Close, contentDescription = "고르기 끝내기") }
                    },
                    actions = { TextButton(onClick = vm::selectAll) { Text("모두 선택") } },
                )
            } else {
                TopAppBar(
                    title = { Text(stringResource(R.string.app_name)) },
                    actions = {
                        val systemDark = isSystemInDarkTheme()
                        val dark = settings.theme.isDark(systemDark)
                        IconButton(onClick = onOpenPlayer) { Icon(Icons.Filled.PlayArrow, contentDescription = "플레이어 (기기 동영상 보기)") }
                        IconButton(onClick = onOpenCutter) { Icon(com.subtitlemaker.app.ui.AppIcons.Cut, contentDescription = "동영상 편집") }
                        IconButton(onClick = onOpenTools) { Icon(Icons.Filled.Build, contentDescription = "도구 (형식 바꾸기·업스케일·이름 바꾸기)") }
                        IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = "설정") }
                        Box {
                            IconButton(onClick = { moreMenu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "더 보기") }
                            DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text(if (dark) "라이트 모드로 바꾸기" else "다크 모드로 바꾸기") },
                                    leadingIcon = { Icon(if (dark) AppIcons.Sun else AppIcons.Moon, contentDescription = null) },
                                    onClick = { moreMenu = false; vm.toggleTheme(systemDark) },
                                )
                                Text(
                                    "목록 정리 (파일은 그대로)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                                CLEANUP_LABELS.forEach { (kind, label) ->
                                    val n = JobListing.cleanupTargets(visible, kind).size
                                    DropdownMenuItem(
                                        text = { Text("$label 지우기 ($n)") },
                                        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                                        enabled = n > 0,
                                        onClick = { moreMenu = false; cleanup = kind },
                                    )
                                }
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (selecting) {
                val doneCount = BatchSelection.exportable(selected).size
                val needDone = "자막이 완성된 작업을 골라 주세요."
                BottomAppBar {
                    BatchAction(Icons.Filled.Refresh, "다시 시도") { vm.retrySelected() }
                    BatchAction(Icons.AutoMirrored.Filled.List, "SRT 저장") {
                        if (doneCount > 0) exportKind = BatchExport.SRT else vm.message.value = needDone
                    }
                    BatchAction(Icons.Filled.PlayArrow, "동영상 만들기") {
                        if (doneCount > 0) exportKind = BatchExport.VIDEO else vm.message.value = needDone
                    }
                    BatchAction(Icons.Filled.Edit, "이름 바꾸기") { renaming = true }
                    BatchAction(AppIcons.Broom, "원본 지우기") { confirmOriginals = true }
                    BatchAction(Icons.Filled.Delete, "목록에서 지우기") { confirmDelete = true }
                }
            }
        },
        floatingActionButton = {
            if (!selecting) {
                ExtendedFloatingActionButton(
                    onClick = { showSources = true },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("동영상 가져오기") },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val columns = when (settings.homeView) {
            HomeView.LIST -> 1
            HomeView.GRID2 -> 2
            HomeView.GRID3 -> 3
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
        if (jobs.isNotEmpty()) {
            // 탭: 전체·진행·완성·실패, 각 개수. 고른 탭은 밑줄과 색으로 보인다.
            PrimaryTabRow(selectedTabIndex = TAB_LABELS.indexOfFirst { it.first == filter }.coerceAtLeast(0)) {
                TAB_LABELS.forEach { (f, label) ->
                    Tab(
                        selected = filter == f,
                        onClick = { vm.filter.value = f },
                        text = { Text("$label ${tabCounts[f] ?: 0}", maxLines = 1) },
                    )
                }
            }
            // 정렬·보기: 지금 고른 것을 글자로 보여 주는 단추.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    TextButton(onClick = { sortMenu = true }) {
                        Icon(AppIcons.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text((SORT_LABELS.firstOrNull { it.first == settings.homeSort }?.second ?: "정렬") + (if (burnedOnly) " · 영상 있는 것만" else "") + " ▾")
                    }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        SORT_LABELS.forEach { (sort, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                trailingIcon = { if (settings.homeSort == sort) Icon(Icons.Filled.Check, contentDescription = "고름") },
                                onClick = { sortMenu = false; vm.setHomeSort(sort) },
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("자막 입힌 영상 있는 것만") },
                            leadingIcon = { Checkbox(checked = burnedOnly, onCheckedChange = null) },
                            onClick = { sortMenu = false; vm.burnedOnly.value = !burnedOnly },
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Box {
                    TextButton(onClick = { viewMenu = true }) {
                        Icon(if (settings.homeView == HomeView.LIST) AppIcons.ViewList else AppIcons.GridView, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text((VIEW_LABELS.firstOrNull { it.first == settings.homeView }?.second ?: "보기") + " ▾")
                    }
                    DropdownMenu(expanded = viewMenu, onDismissRequest = { viewMenu = false }) {
                        VIEW_LABELS.forEach { (v, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                trailingIcon = { if (settings.homeView == v) Icon(Icons.Filled.Check, contentDescription = "고름") },
                                onClick = { viewMenu = false; vm.setHomeView(v) },
                            )
                        }
                    }
                }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(if (columns == 1) 12.dp else 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val full: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope) -> GridItemSpan = { GridItemSpan(it.maxLineSpan) }
            // 변환·업스케일이 돌고 있으면 여기서도 진행 상태를 본다(알림을 내리지 않아도).
            if (!selecting && convertTasks.isNotEmpty()) {
                item(span = full) { com.subtitlemaker.app.ui.tools.ConvertBanner(onOpen = onOpenTools) }
            }
            missingKey?.let { key ->
                item(span = full) {
                    Card(
                        onClick = onOpenSettings,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                    ) {
                        Text(
                            "설정에서 ${key.displayName()} API 키를 입력하세요",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
            if (jobs.isEmpty()) {
                item(span = full) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 48.dp)) {
                        Text("아직 만든 자막이 없어요.", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "아래 ‘동영상 가져오기’를 눌러 파일 관리자·갤러리 등 원하는 앱에서 동영상을 고르거나, 그 앱에서 동영상을 이 앱으로 공유하세요. 여러 개를 한꺼번에 골라도 돼요.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            } else {
                if (!selecting && !settings.homeTipSeen) {
                    item(span = full) {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp)) {
                                Text(
                                    "• 왼쪽으로 밀면 목록에서 지워져요(파일은 그대로, 되돌리기 가능).\n" +
                                        "• 길게 누르면 여러 개를 골라 다시 시도·저장·이름 바꾸기를 할 수 있어요.\n" +
                                        "• 썸네일을 누르면 장면을 크게 봐요. ⋮에서 열기·지우기.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(onClick = vm::dismissTip, modifier = Modifier.align(Alignment.End)) { Text("알겠어요") }
                            }
                        }
                    }
                }
                if (shown.isEmpty()) {
                    item(span = full) {
                        Text(
                            if (burnedOnly) "이 탭에 자막 입힌 영상이 있는 작업이 없어요." else "이 탭에는 작업이 없어요.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                }
            }
            gridItems(shown, key = { it.id }) { job ->
                val burn = BurnInQueue.stateOf(job.id, burnIns, burnProgress)
                val f = files[job.id]
                val info = TileInfo(
                    job = job,
                    output = outputs[job.id],
                    badge = JobMarks.badge(job),
                    detail = JobMarks.detail(job, queuePos[job.id], counts[job.id]),
                    marks = JobMarks.compact(JobMarks.marks(job, outputs[job.id], burn, f?.burnedExists, f?.audioShort == true, f?.fileIncomplete == true)),
                    burn = burn,
                    selecting = selecting,
                    checked = job.id in selectedIds,
                    cost = costs[job.id],
                )
                val actions = TileActions(onOpen = { onOpenJob(job.id) }, onRetry = { vm.retry(job) }, onRemove = { vm.removeFromList(listOf(job.id)) })
                val onClick = { if (selecting) vm.toggle(job.id) else onOpenJob(job.id) }
                val onLong = { vm.toggle(job.id) }
                val onThumb = { previewId = job.id }
                if (columns == 1) {
                    SwipeToRemove(enabled = !selecting, onRemove = actions.onRemove) {
                        JobListRow(info, vm.thumbnails, actions, onClick, onLong, onThumb)
                    }
                } else {
                    JobGridTile(info, vm.thumbnails, compact = columns == 3, actions = actions, onClick = onClick, onLongClick = onLong, onThumb = onThumb)
                }
            }
        }
        }
    }

    previewId?.let { id ->
        val job = jobs.firstOrNull { it.id == id }
        if (job == null) {
            previewId = null
        } else {
            ThumbnailPreviewSheet(
                job = job,
                output = outputs[id],
                burnedExists = id in burnedIds,
                thumbnails = vm.thumbnails,
                onOpen = { ms ->
                    previewId = null
                    if (ms != null) onOpenJobAt(id, ms) else onOpenJob(id)
                },
                onDismiss = { previewId = null },
            )
        }
    }

    exportKind?.let { kind ->
        val doneCount = BatchSelection.exportable(selected).size
        var mode by remember(kind) { mutableStateOf(settings.defaultMode) }
        AlertDialog(
            onDismissRequest = { exportKind = null },
            title = { Text(if (kind == BatchExport.SRT) "SRT 파일로 저장" else "자막 입힌 동영상 만들기") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (kind == BatchExport.SRT) {
                            "자막이 완성된 ${doneCount}개를 고른 폴더에 한꺼번에 저장해요."
                        } else {
                            "자막이 완성된 ${doneCount}개를 하나씩 차례로 만들어 갤러리의 Movies/SubtitleApp 폴더에 저장해요. 앱을 나가도 계속 만들어요."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("자막 종류", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    SUBTITLE_MODES.forEach { (m, label) ->
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = mode == m, onClick = { mode = m }, role = Role.RadioButton)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = mode == m, onClick = null)
                            Text(label, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    exportKind = null
                    if (kind == BatchExport.SRT) {
                        srtMode = mode
                        folderPicker.launch(null)
                    } else {
                        vm.burnInSelected(mode)
                    }
                }) { Text(if (kind == BatchExport.SRT) "폴더 고르기" else "만들기") }
            },
            dismissButton = { TextButton(onClick = { exportKind = null }) { Text("취소") } },
        )
    }

    if (confirmOriginals && selecting) {
        AlertDialog(
            onDismissRequest = { confirmOriginals = false },
            title = { Text("원본 동영상 지우기") },
            text = {
                Text(
                    "고른 작업 중 자막 입힌 동영상이 갤러리에 있는 것만 원본을 지워요. 안드로이드가 확인 창을 한 번 띄워요. " +
                        "자막과 자막 입힌 동영상은 그대로 남아요.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmOriginals = false; vm.deleteOriginalsSelected() }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { confirmOriginals = false }) { Text("취소") } },
        )
    }

    if (renaming && selecting) {
        // 번호는 지금 화면에 보이는 순서대로 붙인다.
        val ordered = shown.filter { it.id in selectedIds }.ifEmpty { selected }
        RenameDialog(
            jobs = ordered,
            onDismiss = { renaming = false },
            onConfirm = { rule, originals ->
                renaming = false
                vm.renameSelected(ordered, rule, originals)
            },
        )
    }

    cleanup?.let { kind ->
        val targets = JobListing.cleanupTargets(visible, kind)
        val running = targets.count { it.stage in JobQueue.ACTIVE }
        AlertDialog(
            onDismissRequest = { cleanup = null },
            title = { Text("목록에서 ${targets.size}개 지우기") },
            text = {
                Text(
                    "${CLEANUP_LABELS.first { it.first == kind }.second} ${targets.size}개를 목록에서 지울까요? " +
                        "원본 동영상·자막 입힌 영상·저장한 SRT 파일은 그대로예요." +
                        (if (running > 0) " 처리 중이거나 기다리는 ${running}개는 멈춰요." else ""),
                )
            },
            confirmButton = { TextButton(onClick = { cleanup = null; vm.cleanup(kind) }) { Text("지우기") } },
            dismissButton = { TextButton(onClick = { cleanup = null }) { Text("취소") } },
        )
    }

    if (confirmDelete && selecting) {
        val running = selected.count { it.stage in JobQueue.ACTIVE }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("목록에서 ${selected.size}개 지우기") },
            text = {
                Text(
                    "고른 ${selected.size}개를 목록에서 지울까요? 원본 동영상·자막 입힌 영상·저장한 SRT 파일은 그대로예요." +
                        if (running > 0) " 처리 중이거나 기다리는 ${running}개는 멈춰요." else "",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.deleteSelected() }) { Text("지우기") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("취소") } },
        )
    }
}

@Composable
private fun RowScope.BatchAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null)
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 목록 보기의 한 줄을 왼쪽으로 밀면 목록에서 지운다(빨간 바탕에 휴지통). */
@Composable
private fun SwipeToRemove(enabled: Boolean, onRemove: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        gesturesEnabled = enabled,
        onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) onRemove() },
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("목록에서 지우기", color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        },
    ) { content() }
}

/** 다른 화면에서 홈에 부탁하는 것(도구 화면의 이름 바꾸기 바로가기). */
object HomeShortcut {
    val rename = kotlinx.coroutines.flow.MutableStateFlow(false)
}
