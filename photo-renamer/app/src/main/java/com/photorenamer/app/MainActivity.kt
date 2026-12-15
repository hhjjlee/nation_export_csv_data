package com.photorenamer.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.photorenamer.app.share.SharedIntents
import com.photorenamer.app.share.ownsProvider
import com.photorenamer.app.ui.AppNav
import com.photorenamer.app.ui.theme.PhotoRenamerTheme

class MainActivity : ComponentActivity() {
    /** 다른 앱에서 사진을 넘겨받을 때마다 하나씩 는다. 화면은 이 수가 바뀌면 "넘겨받은 사진 확인"을 새로 연다. */
    private var shares by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // 화면이 돌아가거나 앱이 복구되어 다시 만들어진 경우에는, 이미 처리한 공유를 또 받지 않는다.
        if (savedInstanceState == null) accept(intent)
        setContent {
            PhotoRenamerTheme { AppNav(shares = shares) }
        }
    }

    /** 앱이 이미 떠 있을 때 다른 앱에서 또 넘겨받았다. */
    public override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        accept(intent)
    }

    private fun accept(intent: Intent?) {
        val batch = SharedIntents.read(
            intent,
            isOwn = { authority -> ownsProvider(this, authority) },
            sharedWithReadAccess = { uri -> app.sharedWithReadAccess(uri) },
        ) ?: return
        app.sharedBatch = batch
        shares++
    }
}
