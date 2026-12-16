package com.photorenamer.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.photorenamer.app.rename.messageKo
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.ui.gallery.GalleryViewModel
import com.photorenamer.app.ui.gallery.Prepared
import com.photorenamer.app.ui.gallery.PreviewSession
import com.photorenamer.app.ui.gallery.daySections
import com.photorenamer.desktop.AppGraph
import com.photorenamer.desktop.files.FolderGateway.Source
import com.photorenamer.desktop.shell.Intake
import com.photorenamer.desktop.shell.intakeOf
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.nio.file.Path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 받은 것(폴더 열기, 창에 끌어다 놓기, 탐색기 "보내기", 실행 인자)을 목록에 보여 준다.
 * 파일로 받았으면 그 사진들을 모두 골라 둔다. 여기서는 어떤 파일도 바뀌지 않고, 어떤 사진도 AI로 가지 않는다.
 */
suspend fun showIntake(intake: Intake, graph: AppGraph, vm: GalleryViewModel) {
    val source = intake.source
    if (source != Source.None) {
        graph.media.show(source)
        vm.clearSelection()
        // 다른 곳에서 새로 읽기를 다시 시작하면 먼저 시작한 읽기는 취소된다. 끝까지 읽은 목록이 나올 때까지 기다린다.
        while (true) {
            val reading = vm.refresh()
            reading.join()
            if (!reading.isCancelled) break
        }
        // 폴더 기억은 다음에 켤 때를 위한 것일 뿐이다. 여기서 실패해도 지금 연 폴더는 그대로 보여 준다.
        if (source is Source.Folder) {
            try {
                graph.settings.rememberFolder(source.path.toString())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 설정 파일에 쓰지 못했다. 다음에 켤 때 이 폴더가 다시 열리지 않을 뿐이다.
            }
        }
        if (source is Source.Files) {
            val s = vm.state.value
            if (!s.isGroupSelected(s.visible.map { it.uri })) vm.toggleAll()
        }
    }
    // 목록을 읽다 생긴 안내("사진을 불러오지 못했어요")가 있으면 그것을 남긴다.
    intake.notice?.let { if (vm.message.value == null) vm.message.value = it }
}

/** Shift를 누른 채 눌렀는지와, 마지막으로 누른 사진(범위의 한쪽 끝)을 기억한다. */
private class Clicks {
    var shift = false
    var anchor: String? = null
}

/** 사진을 고르는 화면. 고르는 것만으로는 아무 일도 일어나지 않고, [N장 이름 제안받기]를 눌러야 미리보기로 넘어간다. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun GalleryScreen(
    vm: GalleryViewModel,
    graph: AppGraph,
    onPreview: (PreviewSession) -> Unit,
    onHistory: () -> Unit,
    onSettings: () -> Unit,
    /** 폴더를 고르는 창을 띄운다. 취소하면 null. */
    pickFolder: () -> Path?,
) {
    val state by vm.state.collectAsState()
    val source by graph.media.source.collectAsState()
    val engine by vm.engine.collectAsState()
    val message by vm.message.collectAsState()
    val scope = rememberCoroutineScope()
    val clicks = remember { Clicks() }
    var reading by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    var needKey by remember { mutableStateOf<Engine?>(null) }
    var dropping by remember { mutableStateOf(false) }

    suspend fun whileReading(block: suspend () -> Unit) {
        reading = true
        try {
            block()
        } finally {
            reading = false
        }
    }

    // 화면에 들어올 때마다 다시 읽어, 미리보기에서 바뀐 이름을 반영한다.
    LaunchedEffect(Unit) { whileReading { vm.refresh().join() } }

    fun receive(paths: List<Path>) {
        scope.launch {
            whileReading {
                try {
                    showIntake(withContext(graph.io) { intakeOf(paths) }, graph, vm)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    vm.message.value = e.messageKo()
                }
            }
        }
    }

    fun propose() {
        if (preparing) return
        preparing = true
        scope.launch {
            try {
                when (val p = vm.prepare()) {
                    Prepared.Empty -> Unit
                    is Prepared.NeedKey -> needKey = p.engine
                    is Prepared.Ready -> {
                        // 클라우드에만 있던 사진은 이제(사용자가 청했으므로) 열어서 촬영 시각을 채운다.
                        val s = p.session
                        onPreview(PreviewSession(graph.media.withTakenDates(s.photos), s.rules, s.extraInstruction, s.notice, s.titleRules))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                vm.message.value = e.messageKo()
            } finally {
                preparing = false
            }
        }
    }

    fun click(uri: String) {
        val anchor = clicks.anchor
        if (clicks.shift && anchor != null && anchor != uri && state.visible.any { it.uri == anchor }) {
            // 마지막으로 누른 사진부터 여기까지를 한꺼번에 고른다.
            vm.dragStart(anchor)
            vm.dragTo(uri)
            vm.dragEnd()
        } else {
            vm.toggle(uri)
        }
        clicks.anchor = uri
    }

    val dropTarget = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) {
                dropping = true
            }

            override fun onExited(event: DragAndDropEvent) {
                dropping = false
            }

            override fun onEnded(event: DragAndDropEvent) {
                dropping = false
            }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                dropping = false
                val paths = droppedPaths(event)
                if (paths.isEmpty()) return false
                receive(paths)
                return true
            }
        }
    }

    needKey?.let { e ->
        AlertDialog(
            onDismissRequest = { needKey = null },
            title = { Text("API 키가 필요해요") },
            text = { Text("제목을 지으려면 설정에 ${e.label} API 키를 넣어야 해요.") },
            confirmButton = {
                TextButton(onClick = { needKey = null; onSettings() }) { Text("설정 열기") }
            },
            dismissButton = { TextButton(onClick = { needKey = null }) { Text("닫기") } },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .dragAndDropTarget(shouldStartDragAndDrop = { true }, target = dropTarget)
            // 사진을 누르기 직전에 Shift가 눌려 있었는지 적어 둔다(범위 선택).
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) clicks.shift = awaitPointerEvent(PointerEventPass.Initial).keyboardModifiers.isShiftPressed
                }
            }
            .onPreviewKeyEvent {
                clicks.shift = it.isShiftPressed
                false
            },
    ) {
        Column(Modifier.fillMaxSize()) {
            TopBar(onOpen = { pickFolder()?.let { receive(listOf(it)) } }, onHistory = onHistory, onSettings = onSettings)
            HorizontalDivider()
            when {
                source == Source.None -> CenterNote(
                    title = "사진이 든 폴더를 열거나, 사진을 이 창에 끌어다 놓으세요.",
                    body = "고른 사진에만 새 이름을 제안하고, 확인을 눌러야 이름이 바뀌어요. 사진을 지우거나 다른 곳으로 옮기지 않아요.",
                    modifier = Modifier.weight(1f),
                ) {
                    Button(onClick = { pickFolder()?.let { receive(listOf(it)) } }) { Text("폴더 열기") }
                }

                else -> {
                    SourceLine(source, state.photos.size, reading, onRefresh = { scope.launch { whileReading { vm.refresh().join() } } })
                    when {
                        state.photos.isNotEmpty() -> {
                            val all = state.visible.map { it.uri }
                            SelectLine(
                                allSelected = state.isGroupSelected(all),
                                onToggleAll = vm::toggleAll,
                            )
                            PhotoGrid(
                                sections = remember(state.visible) { daySections(state.visible, graph.zone) },
                                today = graph.today(),
                                state = state,
                                graph = graph,
                                onPhoto = ::click,
                                onDay = vm::toggleGroup,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        reading || state.loading -> Working("사진을 읽는 중…", Modifier.weight(1f))
                        else -> CenterNote(
                            title = if (source is Source.Folder) "이 폴더에는 사진이 없어요." else "보여 줄 사진이 없어요.",
                            body = "JPG, PNG, GIF, BMP, WebP 사진의 이름을 바꿀 수 있어요. 폴더 안의 폴더는 보지 않아요.",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    ProposeBar(
                        count = state.selected.size,
                        engine = engine,
                        busy = preparing,
                        onClear = vm::clearSelection,
                        onPropose = ::propose,
                    )
                }
            }
            message?.let { MessageBar(it, onDismiss = { vm.message.value = null }) }
        }
        if (dropping) DropHint()
    }
}

@Composable
private fun TopBar(onOpen: () -> Unit, onHistory: () -> Unit, onSettings: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text("사진 이름 정리", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = onOpen) { Text("폴더 열기") }
        TextButton(onClick = onHistory) { Text("기록") }
        TextButton(onClick = onSettings) { Text("설정") }
    }
}

/** 지금 무엇을 보여 주고 있는지. */
@Composable
private fun SourceLine(source: Source, count: Int, reading: Boolean, onRefresh: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 6.dp),
    ) {
        val where = when (source) {
            is Source.Folder -> source.path.toString()
            is Source.Files -> "넘겨받은 사진"
            Source.None -> ""
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            Text(where, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f, fill = false))
            Text(
                if (reading) "읽는 중…" else "사진 ${count}장",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onRefresh, enabled = !reading) { Text("새로 고침") }
    }
}

@Composable
private fun SelectLine(allSelected: Boolean, onToggleAll: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) {
        TextButton(onClick = onToggleAll) { Text(if (allSelected) "전체 해제" else "전체 선택") }
        Text(
            "사진을 눌러 고르세요. Shift를 누른 채 누르면 그 사이의 사진을 한꺼번에 골라요.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ProposeBar(count: Int, engine: Engine, busy: Boolean, onClear: () -> Unit, onPropose: () -> Unit) {
    Surface(tonalElevation = 3.dp) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                if (count > 0) Text("${count}장 선택됨", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (count > 0) {
                        "버튼을 누르면 고른 사진을 작게 줄여 ${engine.label}(${engine.company})에 보내 제목을 지어요. 이름은 확인을 누른 뒤에 바뀌어요."
                    } else {
                        "이름을 바꿀 사진을 골라 주세요."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (count > 0) TextButton(onClick = onClear) { Text("선택 해제") }
            Button(onClick = onPropose, enabled = count > 0 && !busy) {
                Text(if (count > 0) "${count}장 이름 제안받기" else "이름 제안받기")
            }
        }
    }
}

/** 파일을 끌고 창 위에 올라왔을 때 보여 주는 안내. */
@Composable
private fun DropHint() {
    val shape = RoundedCornerShape(16.dp)
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
            .padding(24.dp)
            .border(2.dp, MaterialTheme.colorScheme.primary, shape),
        contentAlignment = Alignment.Center,
    ) {
        Text("여기에 놓으면 목록에 보여 줘요. 이름은 아직 바뀌지 않아요.", style = MaterialTheme.typography.titleMedium)
    }
}

/** 끌어다 놓은 것 가운데 파일과 폴더의 경로. 글자나 그림 조각처럼 파일이 아닌 것은 빈 목록. */
@OptIn(ExperimentalComposeUiApi::class)
private fun droppedPaths(event: DragAndDropEvent): List<Path> = try {
    val transferable = event.awtTransferable
    if (!transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
        emptyList()
    } else {
        (transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>).orEmpty().mapNotNull { (it as? File)?.toPath() }
    }
} catch (e: Exception) {
    emptyList()
}
