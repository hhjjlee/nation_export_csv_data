package com.subtitlemaker.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.subtitlemaker.app.export.BurnInScheduler
import com.subtitlemaker.app.pipeline.JobQueue
import com.subtitlemaker.app.pipeline.JobScheduler
import com.subtitlemaker.app.pipeline.Notifications
import com.subtitlemaker.app.share.JobStarter
import com.subtitlemaker.app.share.ShareIntentParser
import com.subtitlemaker.app.share.ShareResult
import com.subtitlemaker.app.share.SharedItem
import com.subtitlemaker.app.share.UriAccess
import com.subtitlemaker.app.ui.home.BatchSelection
import com.subtitlemaker.app.ui.AppNav
import com.subtitlemaker.app.ui.theme.SubtitleTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** 열어야 할 작업(공유로 받은 새 작업, 알림 탭). */
    private val openJob = MutableStateFlow<Long?>(null)

    /** 다른 앱에서 "화질 키우기"로 보낸 동영상(주소, 이름). 크기를 고르는 창을 띄운다. */
    private val upscaleShare = MutableStateFlow<List<Pair<Uri, String>>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleIntent(intent)
            resumeQueues()
        }
        setContent {
            val settings by app.settings.settings.collectAsStateWithLifecycle(initialValue = null)
            // 설정을 읽기 전에는 그리지 않는다: 밝게 떴다가 어둡게(또는 그 반대로) 바뀌는 깜빡임을 막는다.
            val theme = settings?.theme
            if (theme != null) {
                val dark = theme.isDark(isSystemInDarkTheme())
                SubtitleTheme(dark) {
                    SystemBars(dark)
                    NotificationPermission()
                    val target by openJob.collectAsStateWithLifecycle()
                    val upscale by upscaleShare.collectAsStateWithLifecycle()
                    AppNav(openJob = target, onOpenJobHandled = { openJob.value = null }, upscaleShare = upscale, onUpscaleShareHandled = { upscaleShare.value = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val jobId = intent.getLongExtra(Notifications.EXTRA_JOB_ID, -1L)
        if (jobId >= 0) {
            openJob.value = jobId
            return
        }
        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE && action != Intent.ACTION_VIEW) return
        // 공유는 EXTRA_STREAM, 파일 관리자의 "다른 앱으로 열기"는 data로 온다.
        val uris = if (action == Intent.ACTION_VIEW) listOfNotNull(intent.data) else sharedUris(intent)
        val items = uris.map { uri ->
            // 보낸 앱이 "video/*"처럼 넓게 적었으면 실제 파일 형식을, 판별이 안 되면 보낸 앱의 값을 쓴다.
            val mime = runCatching { contentResolver.getType(uri) }.getOrNull()?.takeIf { it.startsWith("video/") } ?: intent.type
            SharedItem(uri.toString(), mime, JobStarter.queryDisplayName(this, uri))
        }
        // 공유 목록의 "화질 키우기"로 들어왔으면 자막 작업이 아니라 업스케일.
        val toUpscale = intent.component?.className?.endsWith(".UpscaleShare") == true
        // "자막 플레이어로 재생"으로 들어왔으면 작업을 만들지 않고 바로 튼다.
        val toPlay = intent.component?.className?.endsWith(".PlayVideo") == true
        when (val r = ShareIntentParser.parse(action, items)) {
            null -> {}
            is ShareResult.Rejected -> Toast.makeText(this, r.messageKo, Toast.LENGTH_LONG).show()
            is ShareResult.Videos -> {
                val videos = r.videos.map { Uri.parse(it.uri) to it.displayName }
                videos.forEach { (uri, _) -> UriAccess.keep(this, uri) }
                if (toPlay) {
                    com.subtitlemaker.app.play.PlaySession.open(videos.map { (uri, name) -> com.subtitlemaker.app.play.PlayItem(uri, name.ifBlank { "동영상" }) })
                    return
                }
                if (toUpscale) {
                    upscaleShare.value = videos.map { (uri, name) -> uri to name.ifBlank { "video.mp4" } }
                    return
                }
                lifecycleScope.launch {
                    val ids = JobStarter.startAll(this@MainActivity, videos)
                    val note = BatchSelection.skippedNote(ids.size + r.skipped, ids.size, "동영상이 아닌 파일")
                    if (ids.size == 1) {
                        openJob.value = ids.first()
                        if (note.isNotEmpty()) Toast.makeText(this@MainActivity, "동영상 1개를 맡겼어요.$note", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this@MainActivity, "동영상 ${ids.size}개를 맡겼어요. 설정한 수만큼 함께 자막을 만들어요.$note", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    /** 공유받은 파일 주소들(하나: EXTRA_STREAM, 여러 개: EXTRA_STREAM 목록). 없으면 clipData에서 찾는다. */
    private fun sharedUris(intent: Intent): List<Uri> {
        val fromExtra = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
        if (fromExtra.isNotEmpty()) return fromExtra
        val clip = intent.clipData ?: return emptyList()
        val all = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        return if (intent.action == Intent.ACTION_SEND_MULTIPLE) all else all.take(1)
    }

    /** 앱을 열 때, 남은 작업이 있으면 처리기를 다시 깨운다(예전 버전에서 넘어왔거나 처리기가 멈춘 경우). */
    private fun resumeQueues() {
        lifecycleScope.launch {
            if (JobQueue.next(app.store.observeAll().first()) != null) JobScheduler.kick(this@MainActivity)
            if (app.burnIns.peek() != null) BurnInScheduler.kick(this@MainActivity)
        }
    }
}

/**
 * 상태 표시줄과 내비게이션 바를 화면 밝기에 맞춘다. 밝은 화면에서 아이콘(시계·배터리)이 하얗게 남으면 보이지 않는다.
 * Android 15부터는 앱이 막대 뒤까지 그리므로 아이콘 색만 바꾸고, 그 전 버전은 막대 색도 화면 바탕색으로 칠한다.
 */
@Composable
private fun SystemBars(dark: Boolean) {
    val view = LocalView.current
    val background = MaterialTheme.colorScheme.surface.toArgb()
    SideEffect {
        val window = (view.context as? Activity)?.window ?: return@SideEffect
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            @Suppress("DEPRECATION")
            window.statusBarColor = background
            @Suppress("DEPRECATION")
            window.navigationBarColor = background
        }
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
}

@Composable
private fun NotificationPermission() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
