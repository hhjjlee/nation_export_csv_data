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
import com.subtitlemaker.app.pipeline.Notifications
import com.subtitlemaker.app.share.JobStarter
import com.subtitlemaker.app.share.ShareIntentParser
import com.subtitlemaker.app.share.ShareResult
import com.subtitlemaker.app.ui.AppNav
import com.subtitlemaker.app.ui.theme.SubtitleTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** 열어야 할 작업(공유로 받은 새 작업, 알림 탭). */
    private val openJob = MutableStateFlow<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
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
        val stream: Uri? = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        // 보낸 앱이 "video/*"처럼 넓게 적었으면 실제 파일 형식을, 판별이 안 되면 보낸 앱의 값을 쓴다.
        val mime = stream?.let { contentResolver.getType(it) }?.takeIf { it.startsWith("video/") } ?: intent.type
        val name = stream?.let { JobStarter.queryDisplayName(this, it) }
        when (val r = ShareIntentParser.parse(intent.action, mime, stream?.toString(), name)) {
            null -> {}
            is ShareResult.Rejected -> Toast.makeText(this, r.messageKo, Toast.LENGTH_LONG).show()
            is ShareResult.Video -> lifecycleScope.launch {
                openJob.value = JobStarter.start(this@MainActivity, Uri.parse(r.uri), r.displayName)
            }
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
