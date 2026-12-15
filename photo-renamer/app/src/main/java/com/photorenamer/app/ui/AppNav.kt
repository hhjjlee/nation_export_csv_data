package com.photorenamer.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.photorenamer.app.ui.gallery.GalleryScreen
import com.photorenamer.app.ui.history.HistoryScreen
import com.photorenamer.app.ui.preview.PreviewScreen
import com.photorenamer.app.ui.settings.SettingsScreen

private const val RENAMED = "renamed"

/** 경로: gallery(홈), preview(미리보기), history(기록), settings(설정). */
@Composable
fun AppNav() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = "gallery") {
        composable("gallery") { entry ->
            val renamed by entry.savedStateHandle.getStateFlow(RENAMED, false).collectAsStateWithLifecycle()
            GalleryScreen(
                renamed = renamed,
                onRenamedHandled = { entry.savedStateHandle[RENAMED] = false },
                onPreview = { nav.open("preview") },
                onOpenHistory = { nav.open("history") },
                onOpenSettings = { nav.open("settings") },
            )
        }
        composable("preview") {
            PreviewScreen(
                onBack = { nav.back() },
                onDone = {
                    // 갤러리에 "이름을 바꾸고 돌아왔다"고 알려 선택을 풀게 한다.
                    nav.previousBackStackEntry?.savedStateHandle?.set(RENAMED, true)
                    nav.back()
                },
                onOpenSettings = { nav.open("settings") },
            )
        }
        composable("history") { HistoryScreen(onBack = { nav.back() }) }
        composable("settings") { SettingsScreen(onBack = { nav.back() }) }
    }
}

/** 빠르게 두 번 눌러도 같은 화면이 두 겹으로 쌓이지 않게 한다. */
private fun NavController.open(route: String) = navigate(route) { launchSingleTop = true }

/** 빠르게 두 번 눌러도 홈 화면까지 닫히지 않게 한다. */
private fun NavController.back() {
    if (previousBackStackEntry != null) popBackStack()
}
