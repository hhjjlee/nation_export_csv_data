package com.photorenamer.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.photorenamer.desktop.shell.Launch
import com.photorenamer.desktop.shell.SingleInstance
import com.photorenamer.desktop.shell.defaultSendTo
import com.photorenamer.desktop.shell.launchArguments
import com.photorenamer.desktop.store.AppDirs
import com.photorenamer.desktop.store.platformCipher
import com.photorenamer.desktop.ui.App
import java.awt.Component
import java.awt.Dimension
import java.io.File
import java.nio.file.Path
import javax.swing.JFileChooser
import javax.swing.UIManager
import kotlin.system.exitProcess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** 창을 닫을 때, 진행 중인 이름 바꾸기가 끝나기를 기다리는 가장 긴 시간. */
private const val CLOSE_WAIT_MS = 15_000L

/** 자기 점검이 어디선가 멈춰 버려도 이 시간이 지나면 끝낸다. */
private const val SELF_CHECK_LIMIT_MS = 180_000L

fun main(javaArgs: Array<String>) {
    // 자바가 건네준 인자는 한글이나 그림 글자가 깨져 있을 수 있다. 윈도우가 받은 원래 것을 쓴다.
    val args = launchArguments(javaArgs.toList())
    selfCheckTarget(args.toTypedArray())?.let { report ->
        Thread({
            Thread.sleep(SELF_CHECK_LIMIT_MS)
            Runtime.getRuntime().halt(3)
        }, "self-check-limit").apply { isDaemon = true }.start()
        exitProcess(SelfCheck.run(report, received = selfCheckReceived(args)))
    }

    val dataDir = AppDirs.dataDir()
    val instance = SingleInstance(dataDir)
    // 다른 실행이 넘겨줄 때마다 하나씩 올라간다. 창은 이것을 보고 앞으로 나온다.
    val wake = MutableStateFlow(0)
    val launch = Launch(instance, onHandedOver = { wake.update { it + 1 } })
    val made = lazy { AppGraph(dataDir, platformCipher(), sendTo = defaultSendTo()) }
    if (!launch.start(args, lastFolder = { made.value.settings.lastFolder })) {
        // 이미 떠 있는 창이 받았다. 이 실행은 할 일이 없다.
        instance.close()
        return
    }
    val graph = made.value

    // "보내기" 메뉴의 바로 가기에는 실행 파일의 위치가 적혀 있다. 프로그램 폴더를 옮겼을 수 있으니 지금 위치로 다시 적는다.
    graph.sendTo?.let { sendTo ->
        Thread({ if (sendTo.installed()) sendTo.install() }, "send-to").apply { isDaemon = true }.start()
    }
    // 폴더를 고르는 창이 윈도우의 모양을 따르게 한다(앱 화면의 모양과는 상관없다).
    try {
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName())
    } catch (e: Exception) {
        // 기본 모양으로도 고를 수 있다.
    }

    application {
        val state = rememberWindowState(size = DpSize(1100.dp, 760.dp), position = WindowPosition(Alignment.Center))
        val scope = rememberCoroutineScope()
        var closing by remember { mutableStateOf(false) }
        Window(
            onCloseRequest = {
                if (!closing) {
                    closing = true
                    // 자리부터 내놓아, 닫히는 동안 다시 켠 실행이 사라지는 창에 넘겨주지 않게 한다.
                    instance.close()
                    // 이름을 바꾸는 중이면 그 일이 끝난 뒤에 끝낸다(파일 이름과 기록이 어긋나지 않게).
                    scope.launch {
                        withTimeoutOrNull(CLOSE_WAIT_MS) { graph.awaitWork() }
                        graph.close()
                        exitApplication()
                    }
                }
            },
            state = state,
            title = "사진 이름 정리",
            visible = !closing,
        ) {
            LaunchedEffect(Unit) { window.minimumSize = Dimension(760, 520) }
            val wakes by wake.collectAsState()
            LaunchedEffect(wakes) { if (wakes > 0) bringToFront(window, state) }
            App(graph, launch.incoming, pickFolder = { chooseFolder(window, graph.settings.lastFolder) })
        }
    }
}

/** 폴더를 고르는 창. 지난번에 연 폴더에서 시작한다. 취소하면 null. */
private fun chooseFolder(parent: Component, lastFolder: String?): Path? {
    val start = lastFolder?.let { File(it) }?.takeIf { it.isDirectory }
    val chooser = JFileChooser(start).apply {
        dialogTitle = "사진이 든 폴더 고르기"
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
        isMultiSelectionEnabled = false
    }
    if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return null
    return (chooser.selectedFile ?: chooser.currentDirectory)?.toPath()
}

/** 최소화돼 있거나 다른 창 뒤에 있는 창을 앞으로 가져온다. */
private fun bringToFront(window: ComposeWindow, state: WindowState) {
    state.isMinimized = false
    // 윈도우는 다른 프로그램의 창이 스스로 앞으로 나서는 것을 막는다. 잠깐 "항상 위"로 올렸다가 내린다.
    window.isAlwaysOnTop = true
    window.toFront()
    window.requestFocus()
    window.isAlwaysOnTop = false
}
