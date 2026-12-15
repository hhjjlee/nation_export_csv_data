package com.photorenamer.app

import android.app.Application
import android.content.Context
import android.os.Process
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.photorenamer.app.ai.PhotoNamer
import com.photorenamer.app.ai.SettingsNamer
import com.photorenamer.app.history.AppDatabase
import com.photorenamer.app.history.HistoryStore
import com.photorenamer.app.history.RoomHistoryStore
import com.photorenamer.app.learn.RuleLearner
import com.photorenamer.app.learn.SettingsRuleLearner
import com.photorenamer.app.media.BitmapImageEncoder
import com.photorenamer.app.media.ImageSource
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.media.MediaStoreGateway
import com.photorenamer.app.settings.KeystoreCipher
import com.photorenamer.app.settings.SettingsRepository
import com.photorenamer.app.share.MediaStoreSharedResolver
import com.photorenamer.app.share.SharedBatch
import com.photorenamer.app.share.SharedPhotoResolver
import com.photorenamer.app.ui.gallery.hasMediaLocation
import com.photorenamer.app.ui.gallery.PreviewSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** 설정 파일이 깨져 읽을 수 없으면(저장 중 전원이 꺼진 경우 등) 앱이 죽는 대신 기본값으로 다시 시작한다. */
private val Context.settingsStore by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * 앱 전체에서 하나만 쓰는 갤러리 접근·기록·설정.
 * 기기 없이는 돌릴 수 없는 부품(설정 저장, 사진 읽기, 제목 엔진, 규칙 엔진)은 화면 흐름 테스트가 바꿔 끼울 수 있게 열어 둔다.
 */
open class App : Application() {
    /** 화면을 닫아도 끝까지 가야 하는 일(이름 바꾸기·되돌리기)에 쓴다. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val media: MediaGateway by lazy { MediaStoreGateway(contentResolver) }
    open val images: ImageSource by lazy { BitmapImageEncoder(contentResolver) }
    val history: HistoryStore by lazy { RoomHistoryStore(AppDatabase.open(this)) }
    open val settings: SettingsRepository by lazy { SettingsRepository(settingsStore, KeystoreCipher()) }
    open val namer: PhotoNamer by lazy { SettingsNamer(settings) }

    /** 사용자가 고친 이름에서 이름 규칙을 찾는다. 제목을 짓는 것과 같은 엔진을 쓴다. */
    open val ruleLearner: RuleLearner by lazy { SettingsRuleLearner(settings) }

    /** 다른 앱에서 넘겨받은 사진의 원본을 갤러리에서 찾는다. */
    val sharedPhotos: SharedPhotoResolver by lazy {
        MediaStoreSharedResolver(
            resolver = contentResolver,
            media = media,
            // 한 폰 안의 사용자(개인·업무 프로필 등)마다 앱 번호가 이만큼씩 떨어져 있다.
            ownUserId = Process.myUid() / UIDS_PER_USER,
            canReadOriginals = { hasMediaLocation(this) },
        )
    }

    /** 갤러리에서 고른 사진을 미리보기로 넘기는 자리. 앱이 다시 만들어지면 비어 있고, 그때 미리보기는 갤러리로 돌아간다. */
    @Volatile var previewSession: PreviewSession? = null

    /** 다른 앱에서 방금 넘겨받은 사진 주소. "넘겨받은 사진 확인" 화면이 가져간다. 앱이 다시 만들어지면 비어 있다. */
    @Volatile var sharedBatch: SharedBatch? = null

    private companion object {
        const val UIDS_PER_USER = 100_000
    }
}

val Context.app: App get() = applicationContext as App
