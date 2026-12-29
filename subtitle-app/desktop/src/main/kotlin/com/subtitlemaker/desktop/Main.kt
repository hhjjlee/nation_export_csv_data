package com.subtitlemaker.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.datatransfer.Transferable
import com.subtitlemaker.desktop.ui.AppTheme
import com.subtitlemaker.desktop.ui.EditorScreen
import com.subtitlemaker.desktop.ui.HomeScreen
import com.subtitlemaker.desktop.ui.SettingsScreen
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDropEvent
import java.io.File
import javax.swing.JOptionPane
import javax.swing.UIManager
import kotlin.system.exitProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image

/** 창 아이콘(실행 파일 아이콘과 같은 그림). 읽지 못하면 기본 아이콘. */
private fun loadIcon(): Painter? = try {
    Screen::class.java.getResourceAsStream("/icon.png")?.use { BitmapPainter(Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap()) }
} catch (_: Exception) {
    null
}

/**
 * 창에 끌어다 놓은 것에서 파일 목록을 꺼낸다.
 * 파일 목록이 아니거나(글자·그림 등) 꺼내다 오류가 나면 예외를 삼키고 빈 목록을 돌려준다.
 */
fun droppedFiles(transferable: Transferable): List<File> = try {
    if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
        (transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>).orEmpty().filterIsInstance<File>()
    } else {
        emptyList()
    }
} catch (_: Exception) {
    emptyList()
}

/** 지금 보이는 화면. */
sealed interface Screen {
    data object Home : Screen
    data object Settings : Screen
    data class Editor(val jobId: Long) : Screen
}

fun main() {
    try {
        // 폴더 고르기 창 등 Swing 창을 Windows 모양으로.
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName())
    } catch (_: Exception) {
    }
    val dirs = AppDirs.default()
    val log = ErrorLog(File(dirs.root, "error-log.txt"))
    Thread.setDefaultUncaughtExceptionHandler { t, e -> log.write("처리하지 못한 오류 (${t.name})", e) }
    val instance = SingleInstance.acquire(dirs.root)
    if (instance == null) {
        JOptionPane.showMessageDialog(
            null,
            "자막 만들기가 이미 실행 중이에요.\n작업 표시줄에서 열려 있는 창을 찾아 주세요.",
            "자막 만들기",
            JOptionPane.INFORMATION_MESSAGE,
        )
        return
    }
    val app = try {
        AppContainer(dirs).also { it.start() }
    } catch (e: Exception) {
        log.write("시작", e)
        JOptionPane.showMessageDialog(
            null,
            "프로그램을 시작하지 못했어요.\n${e.message}\n\n자세한 기록: ${log.file.path}",
            "자막 만들기",
            JOptionPane.ERROR_MESSAGE,
        )
        exitProcess(2) // 실행기에 "이미 알렸다"고 전한다.
    }
    val appIcon = loadIcon()
    application {
        val state = rememberWindowState(size = DpSize(1280.dp, 820.dp), position = WindowPosition(Alignment.Center))
        var askClose by remember { mutableStateOf(false) }
        var closing by remember { mutableStateOf(false) }
        val appScope = rememberCoroutineScope()

        /**
         * 하던 일을 멈추고 띄워 둔 ffmpeg를 모두 끝낸 다음에 창을 닫고 프로그램을 끝낸다.
         * (Windows에서는 이렇게 하지 않으면 창을 닫은 뒤에도 ffmpeg가 뒤에서 계속 돈다.)
         * 뒷정리는 창이 있는 동안에 한다: 창을 없앤 뒤에 하면 프로그램 종료가 늦어져, 종료와 창 정리가 겹칠 수 있다.
         */
        fun close() {
            if (closing) return
            closing = true
            appScope.launch {
                withContext(Dispatchers.IO) {
                    try {
                        app.shutdown()
                    } catch (e: Exception) {
                        log.write("끝내기", e)
                    }
                }
                exitApplication()
            }
        }
        Window(
            // 작업 중에 닫으면 하던 일이 멈추므로 먼저 물어본다.
            onCloseRequest = { if (app.isWorking()) askClose = true else close() },
            title = "자막 만들기",
            state = state,
            icon = appIcon,
        ) {
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                // 탐색기에서 동영상(또는 폴더)을 창에 끌어다 놓으면 대기열에 넣는다.
                window.contentPane.dropTarget = DropTarget().apply {
                    addDropTargetListener(object : DropTargetAdapter() {
                        override fun drop(e: DropTargetDropEvent) {
                            e.acceptDrop(DnDConstants.ACTION_COPY)
                            val files = droppedFiles(e.transferable)
                            e.dropComplete(true)
                            if (files.isEmpty()) return
                            scope.launch {
                                val n = app.addFiles(files)
                                app.messages.tryEmit(if (n > 0) "동영상 ${n}개를 넣었어요." else "넣을 수 있는 동영상이 없어요.")
                            }
                        }
                    })
                }
            }
            App(
                app,
                onPickVideos = { com.subtitlemaker.desktop.ui.pickVideos(window) },
                askClose = askClose,
                closing = closing,
                onCloseAnswer = { yes ->
                    askClose = false
                    if (yes) close()
                },
            )
        }
    }
    // 창을 닫을 때까지 잠금을 붙잡아 둔다(가비지 수집으로 풀리지 않게).
    instance.close()
}

/**
 * [askClose]가 true면 "작업 중인데 닫을까요?"를 묻고 답을 [onCloseAnswer]로 알린다(true = 닫는다).
 * [closing]이면 닫기 전 뒷정리 중이라는 것을 보여 준다(보통은 눈에 띄지 않을 만큼 짧다).
 */
@Composable
fun App(
    app: AppContainer,
    onPickVideos: () -> List<File>,
    askClose: Boolean = false,
    closing: Boolean = false,
    onCloseAnswer: (Boolean) -> Unit = {},
) {
    val settings by app.settings.settings.collectAsState()
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        launch { app.messages.collect { snackbar.showSnackbar(it) } }
        app.burn.events.collect { snackbar.showSnackbar(it.message) }
    }
    AppTheme(settings.theme) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                when (val s = screen) {
                    Screen.Home -> HomeScreen(app, onPickVideos, onOpen = { screen = Screen.Editor(it) }, onSettings = { screen = Screen.Settings })
                    Screen.Settings -> SettingsScreen(app, onBack = { screen = Screen.Home })
                    is Screen.Editor -> EditorScreen(app, s.jobId, onBack = { screen = Screen.Home })
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                if (closing) {
                    // 뒷정리가 길어질 때(최대 몇 초)만 보인다. 그동안 다른 단추가 눌리지 않게 화면을 덮는다.
                    Box(
                        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f)).pointerInput(Unit) {},
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(shape = MaterialTheme.shapes.medium, tonalElevation = 6.dp) {
                            Text("하던 작업을 멈추고 닫는 중…", Modifier.padding(horizontal = 28.dp, vertical = 18.dp))
                        }
                    }
                }
            }
        }
        if (askClose && !closing) {
            AlertDialog(
                onDismissRequest = { onCloseAnswer(false) },
                title = { Text("아직 작업 중이에요. 닫을까요?") },
                text = {
                    Text(
                        "지금 닫으면 하던 작업이 멈춰요.\n" +
                            "• 자막 만들기는 다음에 켜면 멈춘 곳부터 이어서 해요.\n" +
                            "• 자막 입힌 동영상은 다음에 켜면 처음부터 다시 만들어요.",
                    )
                },
                confirmButton = { TextButton(onClick = { onCloseAnswer(true) }) { Text("닫기") } },
                dismissButton = { TextButton(onClick = { onCloseAnswer(false) }) { Text("계속 작업하기") } },
            )
        }
    }
}
