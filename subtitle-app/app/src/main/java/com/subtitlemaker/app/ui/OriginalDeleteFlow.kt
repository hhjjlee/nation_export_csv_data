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
import com.subtitlemaker.app.export.BurnedVideos
import com.subtitlemaker.app.export.OriginalDeleter
import com.subtitlemaker.app.export.OriginalDeletion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 원본 동영상 지우기의 한 번의 흐름: 대상 고르기 → 갤러리 주소 찾기 → 안드로이드 확인 창 → 정말 지워졌는지 보고 기록.
 * 확인 창은 화면이 띄운다([OriginalDeleteEffects]).
 */
class OriginalDeleteFlow(private val app: App, private val scope: CoroutineScope, private val say: (String) -> Unit) {
    val sender = MutableStateFlow<IntentSender?>(null)
    val needPermission = MutableStateFlow(false)
    private val deleter = OriginalDeleter(app)
    private var targets: Map<Long, Uri> = emptyMap()
    private var done = 0
    private var notes = emptyList<String>()
    private var auto = false

    val busy get() = targets.isNotEmpty()

    /** [auto]: 설정의 자동 지우기(앱을 열 때). 그때는 지울 수 없는 것도 대기 목록에서 뺀다(매번 묻지 않게). */
    fun start(jobIds: Collection<Long>, auto: Boolean = false) {
        if (busy || jobIds.isEmpty()) return
        this.auto = auto
        scope.launch {
            val jobs = app.store.observeAll().first().filter { it.id in jobIds }
            val outputs = app.outputs.all.value
            var noBurn = 0
            var manual = 0
            var gone = 0
            val found = mutableMapOf<Long, Uri>()
            for (j in jobs) {
                val out = outputs[j.id]
                if (out?.originalDeletedAt != null) continue
                val exists = withContext(Dispatchers.IO) { BurnedVideos.exists(app, out, j.displayName) }
                if (!OriginalDeletion.eligible(j, out, exists)) {
                    noBurn++
                    continue
                }
                val uri = deleter.locate(j.sourceUri)
                when {
                    uri != null -> found[j.id] = uri
                    deleter.sourceGone(j.sourceUri) -> {
                        app.outputs.originalDeleted(j.id)
                        gone++
                    }
                    else -> manual++
                }
            }
            val missing = jobIds.toSet() - jobs.map { it.id }.toSet()
            val settled = jobIds.toSet() - found.keys
            if (auto || missing.isNotEmpty()) app.pendingDeletes.remove(if (auto) settled else missing)
            notes = buildList {
                if (noBurn > 0) add("자막 입힌 영상이 없어 원본 ${noBurn}개는 지우지 않았어요.")
                if (manual > 0) add("원본 ${manual}개는 이 앱에서 지울 수 없어요. 파일 관리자에서 지워 주세요.")
            }
            done = gone
            if (found.isEmpty()) {
                finish()
                return@launch
            }
            targets = found
            ask()
        }
    }

    private suspend fun ask() {
        val uris = targets.values.toList()
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            val granted = ContextCompat.checkSelfPermission(app, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                needPermission.value = true
                return
            }
            deleter.deleteDirect(uris)
            settle()
            return
        }
        val s = deleter.request(uris)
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
                // 29는 한 번에 하나씩: 확인한 것을 지우고, 남은 게 있으면 다시 묻는다.
                targets.values.forEach { u -> if (deleter.stillExists(u)) deleter.deleteDirect(listOf(u)) }
                val gone = targets.filterValues { !deleter.stillExists(it) }
                record(gone.keys)
                targets = targets - gone.keys
                if (targets.isNotEmpty()) ask() else finish()
            } else {
                settle()
            }
        }
    }

    private suspend fun settle() {
        val gone = targets.filterValues { !deleter.stillExists(it) }.keys
        record(gone)
        targets = emptyMap()
        finish()
    }

    private suspend fun record(ids: Set<Long>) {
        ids.forEach { app.outputs.originalDeleted(it) }
        app.pendingDeletes.remove(ids)
        done += ids.size
    }

    private fun cancel() {
        targets = emptyMap()
        say((listOf(if (done > 0) "원본 ${done}개를 지우고 나머지는 취소했어요." else "원본 지우기를 취소했어요.") + notes).joinToString(" "))
    }

    private fun finish() {
        val head = if (done > 0) listOf("원본 ${done}개를 지웠어요.") else emptyList()
        val text = (head + notes).joinToString(" ")
        if (text.isNotBlank()) say(text)
    }
}

/** [flow]의 확인 창·권한 요청을 이 화면에서 띄운다. */
@Composable
fun OriginalDeleteEffects(flow: OriginalDeleteFlow) {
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
