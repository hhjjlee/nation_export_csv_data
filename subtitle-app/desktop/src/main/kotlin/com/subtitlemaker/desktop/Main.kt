package com.subtitlemaker.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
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
import javax.swing.UIManager
import kotlinx.coroutines.launch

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
    val app = AppContainer()
    app.start()
    application {
        val state = rememberWindowState(size = DpSize(1280.dp, 820.dp), position = WindowPosition(Alignment.Center))
        Window(onCloseRequest = ::exitApplication, title = "자막 만들기", state = state) {
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                // 탐색기에서 동영상(또는 폴더)을 창에 끌어다 놓으면 대기열에 넣는다.
                window.contentPane.dropTarget = DropTarget().apply {
                    addDropTargetListener(object : DropTargetAdapter() {
                        override fun drop(e: DropTargetDropEvent) {
                            e.acceptDrop(DnDConstants.ACTION_COPY)
                            val files = (e.transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<*>).orEmpty().filterIsInstance<File>()
                            e.dropComplete(true)
                            scope.launch {
                                val n = app.addFiles(files)
                                app.messages.tryEmit(if (n > 0) "동영상 ${n}개를 넣었어요." else "넣을 수 있는 동영상이 없어요.")
                            }
                        }
                    })
                }
            }
            App(app, onPickVideos = { com.subtitlemaker.desktop.ui.pickVideos(window) })
        }
    }
}

@Composable
fun App(app: AppContainer, onPickVideos: () -> List<File>) {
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
            }
        }
    }
}
