package com.subtitlemaker.app

import android.Manifest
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleIntent(intent)
            resumeQueues()
        }
        setContent {
            SubtitleTheme {
                NotificationPermission()
                val target by openJob.collectAsStateWithLifecycle()
                AppNav(openJob = target, onOpenJobHandled = { openJob.value = null })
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
        when (val r = ShareIntentParser.parse(action, items)) {
            null -> {}
            is ShareResult.Rejected -> Toast.makeText(this, r.messageKo, Toast.LENGTH_LONG).show()
            is ShareResult.Videos -> {
                val videos = r.videos.map { Uri.parse(it.uri) to it.displayName }
                videos.forEach { (uri, _) -> UriAccess.keep(this, uri) }
                lifecycleScope.launch {
                    val ids = JobStarter.startAll(this@MainActivity, videos)
                    val note = BatchSelection.skippedNote(ids.size + r.skipped, ids.size, "동영상이 아닌 파일")
                    if (ids.size == 1) {
                        openJob.value = ids.first()
                        if (note.isNotEmpty()) Toast.makeText(this@MainActivity, "동영상 1개를 맡겼어요.$note", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this@MainActivity, "동영상 ${ids.size}개를 맡겼어요. 하나씩 차례로 자막을 만들어요.$note", Toast.LENGTH_LONG).show()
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
