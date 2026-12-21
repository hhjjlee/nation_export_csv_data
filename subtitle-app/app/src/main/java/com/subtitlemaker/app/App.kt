package com.subtitlemaker.app

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import com.subtitlemaker.app.data.AppDatabase
import com.subtitlemaker.app.data.JobStore
import com.subtitlemaker.app.data.RoomJobStore
import com.subtitlemaker.app.export.BurnInQueue
import com.subtitlemaker.app.export.JobOutputs
import com.subtitlemaker.app.pipeline.Notifications
import com.subtitlemaker.app.settings.KeystoreCipher
import com.subtitlemaker.app.settings.SettingsRepository
import com.subtitlemaker.app.sync.SyncFiles
import com.subtitlemaker.app.transcribe.WhisperModelManager
import java.io.File

private val Context.settingsStore by preferencesDataStore(name = "settings")

/** 앱 전체에서 하나만 쓰는 DB·설정·모델 관리자. */
class App : Application() {
    val store: JobStore by lazy { RoomJobStore(AppDatabase.get(this)) }
    val settings: SettingsRepository by lazy { SettingsRepository(settingsStore, KeystoreCipher()) }
    val models: WhisperModelManager by lazy { WhisperModelManager(File(filesDir, "models")) }
    val burnIns: BurnInQueue by lazy { BurnInQueue(File(filesDir, "burnin-queue.txt")) }
    val outputs: JobOutputs by lazy { JobOutputs(File(filesDir, "job-outputs.txt")) }
    val sync: SyncFiles by lazy { SyncFiles(File(filesDir, "sync")) }
    val pendingDeletes: com.subtitlemaker.app.export.PendingDeletes by lazy { com.subtitlemaker.app.export.PendingDeletes(File(filesDir, "pending-deletes.txt")) }
    val cutProjects: com.subtitlemaker.app.cut.CutProjectStore by lazy { com.subtitlemaker.app.cut.CutProjectStore(File(filesDir, "cut-projects")) }
    val usage: com.subtitlemaker.app.usage.UsageStore by lazy { com.subtitlemaker.app.usage.UsageStore(this) }
    val converts: com.subtitlemaker.app.convert.ConvertQueue by lazy { com.subtitlemaker.app.convert.ConvertQueue(this) }
    val thumbnails: com.subtitlemaker.app.ui.thumb.Thumbnails by lazy { com.subtitlemaker.app.ui.thumb.Thumbnails(this) }

    override fun onCreate() {
        super.onCreate()
        Notifications.ensureChannel(this)
        com.subtitlemaker.app.convert.PlayableCopies.init(this)
        usage.install()
    }
}

val Context.app: App get() = applicationContext as App
