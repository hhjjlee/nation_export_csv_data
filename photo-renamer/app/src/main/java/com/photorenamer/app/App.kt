package com.photorenamer.app

import android.app.Application
import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.photorenamer.app.ai.PhotoNamer
import com.photorenamer.app.ai.SettingsNamer
import com.photorenamer.app.history.AppDatabase
import com.photorenamer.app.history.HistoryStore
import com.photorenamer.app.history.RoomHistoryStore
import com.photorenamer.app.media.BitmapImageEncoder
import com.photorenamer.app.media.ImageSource
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.media.MediaStoreGateway
import com.photorenamer.app.settings.KeystoreCipher
import com.photorenamer.app.settings.SettingsRepository
import com.photorenamer.app.ui.gallery.PreviewSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** 설정 파일이 깨져 읽을 수 없으면(저장 중 전원이 꺼진 경우 등) 앱이 죽는 대신 기본값으로 다시 시작한다. */
private val Context.settingsStore by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** 앱 전체에서 하나만 쓰는 갤러리 접근·기록·설정. */
class App : Application() {
    /** 화면을 닫아도 끝까지 가야 하는 일(이름 바꾸기·되돌리기)에 쓴다. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val media: MediaGateway by lazy { MediaStoreGateway(contentResolver) }
    val images: ImageSource by lazy { BitmapImageEncoder(contentResolver) }
    val history: HistoryStore by lazy { RoomHistoryStore(AppDatabase.open(this)) }
    val settings: SettingsRepository by lazy { SettingsRepository(settingsStore, KeystoreCipher()) }
    val namer: PhotoNamer by lazy { SettingsNamer(settings) }

    /** 갤러리에서 고른 사진을 미리보기로 넘기는 자리. 앱이 다시 만들어지면 비어 있고, 그때 미리보기는 갤러리로 돌아간다. */
    @Volatile var previewSession: PreviewSession? = null
}

val Context.app: App get() = applicationContext as App
