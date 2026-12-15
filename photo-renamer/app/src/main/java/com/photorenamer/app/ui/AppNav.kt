package com.photorenamer.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.photorenamer.app.ui.gallery.GalleryScreen
import com.photorenamer.app.ui.history.HistoryScreen
import com.photorenamer.app.ui.preview.PreviewScreen
import com.photorenamer.app.ui.settings.SettingsScreen
import com.photorenamer.app.ui.shared.SharedIntakeScreen

private const val RENAMED = "renamed"
private const val HOME = "gallery"
private const val SHARED = "shared"
private const val PREVIEW = "preview"

/**
 * 경로: gallery(홈), shared(넘겨받은 사진 확인), preview(미리보기), history(기록), settings(설정).
 *
 * [shares]는 다른 앱에서 사진을 넘겨받은 횟수다.
 * - 공유로 앱이 켜졌으면 홈을 거치지 않고 바로 "넘겨받은 사진 확인"에서 시작한다. 홈이 먼저 뜨면 화면이 번쩍이고,
 *   홈과 확인 화면이 사진 접근 권한을 동시에 물어 한쪽이 답을 못 받는다. 이때 뒤로 가기는 홈으로 간다.
 * - 앱이 떠 있을 때 또 넘겨받으면 보고 있던 화면(미리보기 등)을 닫고 새로 연다.
 */
@Composable
fun AppNav(shares: Int = 0) {
    val nav = rememberNavController()
    // 이 화면이 처음 만들어질 때 이미 받은 공유는 시작 화면이 처리한다.
    val alreadyOpened = remember { shares }
    val startedByShare = rememberSaveable { shares > 0 }
    LaunchedEffect(shares) {
        // 보고 있던 미리보기는 닫힌다(분석 취소). 이미 시작된 이름 바꾸기는 화면과 상관없이 끝까지 간다.
        if (shares > alreadyOpened) nav.openShared()
    }
    NavHost(navController = nav, startDestination = if (startedByShare) SHARED else HOME) {
        composable(HOME) { entry ->
            val renamed by entry.savedStateHandle.getStateFlow(RENAMED, false).collectAsStateWithLifecycle()
            GalleryScreen(
                renamed = renamed,
                onRenamedHandled = { entry.savedStateHandle[RENAMED] = false },
                onPreview = { nav.open(PREVIEW) },
                onOpenHistory = { nav.open("history") },
                onOpenSettings = { nav.open("settings") },
            )
        }
        composable(SHARED) { entry ->
            BackHandler(enabled = remember(entry) { nav.previousBackStackEntry == null }) { nav.home() }
            SharedIntakeScreen(
                // 확인 화면은 지나가는 화면이다. 미리보기에서 뒤로 가면 이 화면이 아니라 홈이 나온다.
                onPreview = { nav.navigate(PREVIEW) { popUpTo(SHARED) { inclusive = true } } },
                onHome = { nav.home() },
                onOpenSettings = { nav.open("settings") },
            )
        }
        composable(PREVIEW) { entry ->
            BackHandler(enabled = remember(entry) { nav.previousBackStackEntry == null }) { nav.home() }
            PreviewScreen(
                onBack = { nav.backOrHome() },
                onDone = {
                    // 갤러리에 "이름을 바꾸고 돌아왔다"고 알려 선택을 풀게 한다.
                    nav.previousBackStackEntry?.savedStateHandle?.set(RENAMED, true)
                    nav.backOrHome()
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

private fun NavController.hasHome(): Boolean = runCatching { getBackStackEntry(HOME) }.isSuccess

/** 홈으로 간다. 공유로 켜져서 아직 홈이 없으면 지금 화면들을 닫고 홈을 연다. */
private fun NavController.home() {
    if (currentDestination?.route == HOME) return
    if (hasHome()) popBackStack(HOME, inclusive = false) else navigate(HOME) { popUpTo(graph.id) { inclusive = true } }
}

/** 앞 화면이 있으면 그리로, 없으면(공유로 켜져서 미리보기가 첫 화면이면) 홈으로. */
private fun NavController.backOrHome() {
    if (previousBackStackEntry != null) popBackStack() else home()
}

/** "넘겨받은 사진 확인"을 새로 연다. 홈이 있으면 홈 위에, 없으면 지금 화면들을 닫고 연다. */
private fun NavController.openShared() = navigate(SHARED) {
    if (hasHome()) popUpTo(HOME) else popUpTo(graph.id) { inclusive = true }
}
