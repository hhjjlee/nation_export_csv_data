package com.subtitlemaker.app.ui

import android.Manifest
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.subtitlemaker.app.App
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.export.OriginalDeleter
import com.subtitlemaker.app.export.OriginalDeletion
import com.subtitlemaker.app.export.OriginalKind
import com.subtitlemaker.app.export.OriginalRenamer
import com.subtitlemaker.app.export.SrtFileName
import com.subtitlemaker.app.pipeline.JobQueue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * 고른 작업들의 이름을 한꺼번에 바꾸는 한 번의 흐름:
 * 앱 안 이름 → 갤러리의 자막 입힌 동영상(SUB_…) → (고르면) 원본 동영상 파일(안드로이드 확인 창을 거쳐).
 * 원본 이름을 바꾸면 경로로 된 주소는 끊길 수 있어, 그때는 작업이 갤러리 주소로 원본을 읽게 고친다.
 */
class RenameFlow(private val app: App, private val scope: CoroutineScope, private val say: (String) -> Unit) {
    val sender = MutableStateFlow<IntentSender?>(null)
    val needPermission = MutableStateFlow(false)
    private val renamer = OriginalRenamer(app)
    private val deleter = OriginalDeleter(app)

    private class Target(val job: Job, val uri: Uri, val name: String)

    private var targets: List<Target> = emptyList()
    private var renamed = 0
    private var notes = emptyList<String>()
    private var appCount = 0

    val busy get() = targets.isNotEmpty()

    fun start(jobs: List<Job>, names: List<String>, originals: Boolean) {
        if (busy || jobs.isEmpty()) return
        scope.launch {
            renamed = 0
            var burnedFailed = 0
            var running = 0
            var manual = 0
            val found = mutableListOf<Target>()
            for ((job, name) in jobs.zip(names)) {
                if (name == job.displayName) continue
                app.store.update(job.id) { it.copy(displayName = name) }
                val out = app.outputs.all.value[job.id]
                val burned = out?.burnedUri
                val burnedAt = out?.burnedAt
                if (burned != null && burnedAt != null) {
                    val newUri = renamer.renameOwn(burned, SrtFileName.video(name, app.settings.settings.first().fileNames))
                    if (newUri != null) app.outputs.burned(job.id, newUri, at = burnedAt) else burnedFailed++
                }
                if (!originals) continue
                if (job.stage in JobQueue.ACTIVE) {
                    running++
                    continue
                }
                val uri = renamer.locate(job.sourceUri)
                if (uri == null) manual++ else found += Target(job, uri, name)
            }
            appCount = jobs.zip(names).count { (j, n) -> n != j.displayName }
            notes = buildList {
                if (burnedFailed > 0) add("자막 입힌 영상 ${burnedFailed}개는 이름을 바꾸지 못했어요.")
                if (running > 0) add("처리 중인 ${running}개는 원본 파일 이름을 바꾸지 않았어요(다 된 뒤 다시 해 주세요).")
                if (manual > 0) add("원본 ${manual}개는 이 앱에서 찾을 수 없어 파일 관리자에서 바꿔 주세요.")
            }
            if (found.isEmpty()) {
                finish()
                return@launch
            }
            targets = found
            ask()
        }
    }

    private suspend fun ask() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val granted = ContextCompat.checkSelfPermission(app, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                needPermission.value = true
                return
            }
            settle()
            return
        }
        val first = targets.first()
        val s = renamer.request(targets.map { it.uri }, first.uri to first.name)
        if (s == null) settle() else sender.value = s
    }

    fun onPermission(granted: Boolean) {
        needPermission.value = false
        scope.launch { if (granted) ask() else cancel() }
    }

    fun onConfirm(ok: Boolean) {
        sender.value = null
        scope.launch {
            if (!ok) {
                cancel()
                return@launch
            }
            if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                // 29는 한 번에 하나씩: 허락받은 것을 바꾸고, 남은 게 있으면 다시 묻는다.
                val t = targets.first()
                apply(t)
                targets = targets.drop(1)
                if (targets.isNotEmpty()) ask() else finish()
            } else {
                settle()
            }
        }
    }

    private suspend fun settle() {
        targets.forEach { apply(it) }
        targets = emptyList()
        finish()
    }

    private suspend fun apply(t: Target) {
        if (!renamer.rename(t.uri, t.name)) return
        renamed++
        // 경로로 된 주소(파일 관리자 등)는 이름이 바뀌면 끊긴다. 그때는 갤러리 주소로 원본을 읽게 한다.
        if (OriginalDeletion.kindOf(t.job.sourceUri) != OriginalKind.MEDIA && deleter.sourceGone(t.job.sourceUri)) {
            app.store.update(t.job.id) { it.copy(sourceUri = t.uri.toString()) }
        }
    }

    private fun cancel() {
        targets = emptyList()
        say((listOf("이름 ${appCount}개를 바꿨어요. 원본 파일 이름 바꾸기는 취소했어요.") + notes).joinToString(" "))
    }

    private fun finish() {
        val head = buildString {
            append(if (appCount > 0) "이름 ${appCount}개를 바꿨어요." else "바뀐 이름이 없어요.")
            if (renamed > 0) append(" 원본 파일 ${renamed}개 이름도 바꿨어요.")
        }
        say((listOf(head) + notes).joinToString(" "))
    }
}

/** [flow]의 확인 창·권한 요청을 이 화면에서 띄운다. */
@Composable
fun RenameEffects(flow: RenameFlow) {
    val confirm = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        flow.onConfirm(r.resultCode == android.app.Activity.RESULT_OK)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { flow.onPermission(it) }
    val sender by flow.sender.collectAsStateWithLifecycle()
    val needPermission by flow.needPermission.collectAsStateWithLifecycle()
    LaunchedEffect(sender) {
        sender?.let {
            val launched = runCatching { confirm.launch(IntentSenderRequest.Builder(it).build()) }.isSuccess
            if (!launched) flow.onConfirm(false)
        }
    }
    LaunchedEffect(needPermission) {
        if (needPermission) permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
}
