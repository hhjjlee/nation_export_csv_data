package com.photorenamer.desktop.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.photorenamer.app.rename.messageKo
import com.photorenamer.app.ui.history.HistoryViewModel
import com.photorenamer.app.ui.preview.PreviewViewModel
import com.photorenamer.desktop.AppGraph
import com.photorenamer.desktop.shell.Intake
import com.photorenamer.desktop.shell.isNothing
import java.nio.file.Path
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

private sealed interface Screen {
    data object Gallery : Screen
    data object Preview : Screen
    data object History : Screen

    /** [back]: 설정을 닫으면 돌아갈 화면. */
    data class Settings(val back: Screen) : Screen
}

/**
 * 화면 하나의 로직을 맡아 두는 곳. 그 화면을 떠날 때 [clear]로 치우면, 화면에 딸린 일(분석 요청 등)도 함께 멈춘다.
 * 이름 바꾸기처럼 끝까지 가야 하는 일은 여기에 묶여 있지 않아 계속 간다.
 */
private class Held<T : ViewModel>(private val store: ViewModelStore, val vm: T) {
    fun clear() = store.clear()
}

private inline fun <reified T : ViewModel> hold(crossinline make: () -> T): Held<T> {
    val store = ViewModelStore()
    return Held(store, ViewModelProvider.create(store, viewModelFactory { initializer { make() } })[T::class])
}

/**
 * 앱 전체: 고르기 → 미리보기 → (결과) → 고르기, 그리고 기록·설정.
 * [incoming]은 밖에서 받은 것(실행 인자, 지난번 폴더, 다른 실행이 넘겨준 것)이다. 받은 것은 목록에 보여 줄 뿐이다.
 * [pickFolder]는 폴더를 고르는 창을 띄운다(취소하면 null).
 */
@Composable
fun App(graph: AppGraph, incoming: Flow<Intake>, pickFolder: () -> Path?) {
    val scope = rememberCoroutineScope()
    val gallery = remember(graph) { hold { graph.galleryModel() } }
    var preview by remember { mutableStateOf<Held<PreviewViewModel>?>(null) }
    var history by remember { mutableStateOf<Held<HistoryViewModel>?>(null) }
    var screen by remember { mutableStateOf<Screen>(Screen.Gallery) }

    /** 미리보기를 보는 동안 받은 것. 미리보기를 마치면 보여 준다. */
    var waiting by remember { mutableStateOf<Intake?>(null) }

    DisposableEffect(gallery) {
        onDispose {
            gallery.clear()
            preview?.clear()
            history?.clear()
        }
    }

    suspend fun show(intake: Intake) {
        try {
            showIntake(intake, graph, gallery.vm)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            gallery.vm.message.value = e.messageKo()
        }
    }

    fun leavePreview() {
        preview?.clear()
        preview = null
        screen = Screen.Gallery
        // 미리보기를 보는 동안 받아 둔 것이 있으면 이제 보여 준다.
        waiting?.let { intake ->
            waiting = null
            scope.launch { show(intake) }
        }
    }

    fun leaveHistory() {
        history?.clear()
        history = null
        screen = Screen.Gallery
    }

    LaunchedEffect(incoming) {
        incoming.collect { intake ->
            // 인자 없이 한 번 더 켠 것이면 창만 앞으로 온다(창을 앞으로 가져오는 일은 창을 가진 쪽이 한다).
            if (intake.isNothing) return@collect
            val current = screen
            if (current == Screen.Preview || (current as? Screen.Settings)?.back == Screen.Preview) {
                // 고치던 이름이나 진행 중인 이름 바꾸기를 밀어내지 않는다.
                waiting = intake
                preview?.vm?.message?.value = "새로 받은 사진은 이 미리보기를 마친 뒤에 보여 드려요."
            } else {
                if (current != Screen.Gallery) leaveHistory()
                show(intake)
            }
        }
    }

    AppTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            when (val s = screen) {
                Screen.Gallery -> GalleryScreen(
                    vm = gallery.vm,
                    graph = graph,
                    onPreview = { session ->
                        preview?.clear()
                        preview = hold { graph.previewModel(session) }
                        screen = Screen.Preview
                    },
                    onHistory = {
                        history?.clear()
                        history = hold { graph.historyModel() }
                        screen = Screen.History
                    },
                    onSettings = { screen = Screen.Settings(Screen.Gallery) },
                    pickFolder = pickFolder,
                )

                // 이 화면을 다시 그릴 때마다(설정에 다녀온 뒤에도) 같은 미리보기를 이어서 보여 준다.
                Screen.Preview -> preview?.let { held ->
                    PreviewScreen(held.vm, graph, onBack = ::leavePreview, onSettings = { screen = Screen.Settings(Screen.Preview) })
                }

                Screen.History -> history?.let { held -> HistoryScreen(held.vm, graph, onBack = ::leaveHistory) }

                is Screen.Settings -> SettingsScreen(remember { graph.settingsModel() }, graph.today(), onBack = { screen = s.back })
            }
        }
    }
}
