package com.photorenamer.app.ui

import android.app.Activity
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext

/** 시스템에 "이 사진들을 수정해도 되는지" 물어봐 달라는 요청. */
class ConsentRequest(val uris: List<String>)

/**
 * [request]가 생기면 시스템의 수정 허용 창을 한 번 띄우고 결과를 [onResult]로 알린다.
 * 창을 띄우기 직전에 [onShown]을 불러, 화면이 다시 그려져도 창을 또 띄우지 않게 한다.
 */
@Composable
fun WriteConsentEffect(request: ConsentRequest?, onShown: () -> Unit, onResult: (granted: Boolean) -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        onResult(result.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        onShown()
        try {
            val pending = MediaStore.createWriteRequest(context.contentResolver, r.uris.map(Uri::parse))
            launcher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
        } catch (e: Exception) {
            // 창을 띄우지 못했으면 허용받지 못한 것과 같다. 아무것도 바꾸지 않는다.
            onResult(false)
        }
    }
}
