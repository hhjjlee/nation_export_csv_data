package com.subtitlemaker.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.subtitlemaker.app.app
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.ui.editor.EditorScreen
import com.subtitlemaker.app.ui.home.HomeScreen
import com.subtitlemaker.app.ui.job.JobViewModel
import com.subtitlemaker.app.ui.job.ProgressScreen
import com.subtitlemaker.app.ui.settings.SettingsScreen
import com.subtitlemaker.app.ui.settings.RulesScreen
import com.subtitlemaker.app.ui.settings.SubtitleStyleScreen

/** 경로: home, job/{id}(완료면 편집기, 아니면 진행 화면), settings. */
@Composable
fun AppNav(
    openJob: Long?,
    onOpenJobHandled: () -> Unit,
    upscaleShare: List<Pair<android.net.Uri, String>>? = null,
    onUpscaleShareHandled: () -> Unit = {},
) {
    val nav = rememberNavController()
    if (upscaleShare != null) {
        com.subtitlemaker.app.ui.tools.UpscaleShareDialog(upscaleShare) { started ->
            onUpscaleShareHandled()
            if (started) nav.navigate("tools") { launchSingleTop = true }
        }
    }
    // 어느 화면에서든(다른 앱에서 보낸 동영상 포함) 플레이어를 열라는 신호.
    val openPlayer by com.subtitlemaker.app.play.PlaySession.launch.collectAsStateWithLifecycle()
    LaunchedEffect(openPlayer) {
        if (openPlayer) {
            com.subtitlemaker.app.play.PlaySession.launch.value = false
            nav.navigate("play") { launchSingleTop = true }
        }
    }
    LaunchedEffect(openJob) {
        if (openJob != null) {
            nav.navigate("job/$openJob") { launchSingleTop = true }
            onOpenJobHandled()
        }
    }
    NavHost(navController = nav, startDestination = "home") {
        composable("home") {
            HomeScreen(
                onOpenJob = { nav.navigate("job/$it") },
                onOpenSettings = { nav.navigate("settings") },
                onOpenCutter = { nav.navigate("cuts") },
                onOpenTools = { nav.navigate("tools") },
                onOpenPlayer = { nav.navigate("player") },
                onOpenJobAt = { id, ms -> nav.navigate("job/$id?t=$ms") },
            )
        }
        composable(
            "job/{id}?t={t}",
            arguments = listOf(navArgument("id") { type = NavType.LongType }, navArgument("t") { type = NavType.LongType; defaultValue = -1L }),
        ) { entry ->
            val id = entry.arguments?.getLong("id") ?: return@composable
            val t = entry.arguments?.getLong("t")?.takeIf { it >= 0 }
            JobRoute(id, t, onBack = { nav.popBackStack() }, onOpenSettings = { nav.navigate("settings") })
        }
        composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }, onOpenSubtitleStyle = { nav.navigate("settings/subtitle") }, onOpenRules = { nav.navigate("settings/rules") }, onOpenUsage = { nav.navigate("settings/usage") }) }
        composable("settings/usage") { com.subtitlemaker.app.ui.settings.UsageScreen(onBack = { nav.popBackStack() }) }
        composable("tools") {
            com.subtitlemaker.app.ui.tools.ToolsScreen(
                onBack = { nav.popBackStack() },
                onOpenJobRename = { com.subtitlemaker.app.ui.home.HomeShortcut.rename.value = true; nav.popBackStack() },
                onOpenFolderRename = { nav.navigate("tools/rename") },
            )
        }
        composable("player") { com.subtitlemaker.app.ui.play.PlayLibraryScreen(onBack = { nav.popBackStack() }) }
        composable("play") {
            com.subtitlemaker.app.ui.play.PlayScreen(
                onBack = { nav.popBackStack() },
                onOpenJob = { id, ms -> nav.navigate("job/$id?t=$ms") },
                onOpenCut = { nav.navigate("cut/$it") },
            )
        }
        composable("tools/rename") { com.subtitlemaker.app.ui.tools.FolderRenameScreen(onBack = { nav.popBackStack() }) }
        composable("cuts") {
            com.subtitlemaker.app.ui.cut.CutProjectsScreen(
                onOpen = { nav.navigate("cut/$it") },
                onNew = { nav.navigate("cut/-1") },
                onBack = { nav.popBackStack() },
            )
        }
        composable("cut/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            val id = entry.arguments?.getLong("id")?.takeIf { it >= 0 }
            com.subtitlemaker.app.ui.cut.CutEditorScreen(id, onBack = { nav.popBackStack() })
        }
        composable("settings/rules") { RulesScreen(onBack = { nav.popBackStack() }) }
        composable("settings/subtitle") { SubtitleStyleScreen(onBack = { nav.popBackStack() }) }
    }
}

@Composable
private fun JobRoute(id: Long, startMs: Long?, onBack: () -> Unit, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val vm: JobViewModel = viewModel(key = "job-$id") { JobViewModel(context.app, id) }
    val job by vm.job.collectAsStateWithLifecycle()
    val j = job
    when {
        j == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        j.stage == Stage.DONE -> EditorScreen(j.id, startMs, onBack)
        else -> ProgressScreen(vm, j, onBack, onOpenSettings)
    }
}
