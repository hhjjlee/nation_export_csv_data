package com.photorenamer.desktop

import com.photorenamer.app.ai.PhotoNamer
import com.photorenamer.app.ai.SettingsNamer
import com.photorenamer.app.history.HistoryStore
import com.photorenamer.app.learn.RuleLearner
import com.photorenamer.app.learn.SettingsRuleLearner
import com.photorenamer.app.media.ImageSource
import com.photorenamer.app.settings.SecretCipher
import com.photorenamer.app.ui.gallery.GalleryViewModel
import com.photorenamer.app.ui.gallery.PreviewSession
import com.photorenamer.app.ui.history.HistoryViewModel
import com.photorenamer.app.ui.preview.PreviewViewModel
import com.photorenamer.desktop.files.DesktopImageEncoder
import com.photorenamer.desktop.files.ExifMetaReader
import com.photorenamer.desktop.files.FolderGateway
import com.photorenamer.desktop.files.PhotoMetaReader
import com.photorenamer.desktop.files.Thumbnails
import com.photorenamer.desktop.shell.SendTo
import com.photorenamer.desktop.store.DesktopSettings
import com.photorenamer.desktop.store.JsonHistoryStore
import com.photorenamer.desktop.ui.SettingsModel
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll

/**
 * 앱 전체에서 하나만 쓰는 부품들: 폴더, 사진 읽기, 기록, 설정, AI.
 * 설정과 기록은 [dataDir]에 둔다. 테스트는 AI([namer], [ruleLearner])를 가짜로 바꿔 끼운다.
 */
class AppGraph(
    val dataDir: Path,
    /** API 키를 암호화하는 방법. 없으면 키를 디스크에 쓰지 않는다. */
    cipher: SecretCipher?,
    val zone: ZoneId = ZoneId.systemDefault(),
    /** 날짜 묶음의 "오늘·어제"를 정하는 날. */
    val today: () -> LocalDate = { LocalDate.now(zone) },
    /** 파일을 읽고 쓰는 곳. */
    val io: CoroutineDispatcher = Dispatchers.IO,
    namer: PhotoNamer? = null,
    ruleLearner: RuleLearner? = null,
    /** 탐색기 "보내기" 메뉴. 쓸 수 없는 곳(실행 파일로 뜨지 않았을 때 등)에서는 null. */
    val sendTo: SendTo? = null,
    /** 사진을 줄여 읽는 부품을 감싼다. 테스트가 AI에 가는 것을 들여다볼 때 쓴다. */
    wrapImages: (real: ImageSource, media: FolderGateway) -> ImageSource = { real, _ -> real },
) {
    /** 화면을 닫아도 끝까지 가야 하는 일(이름 바꾸기·되돌리기·규칙 저장)에 쓴다. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val meta: PhotoMetaReader = ExifMetaReader(zone)
    val media = FolderGateway(meta, io)
    val images: ImageSource = wrapImages(DesktopImageEncoder(media, meta, io = io), media)
    val thumbnails = Thumbnails(media, meta, io = io)
    private val historyStore = JsonHistoryStore(dataDir.resolve(HISTORY_FILE), io)
    val history: HistoryStore = historyStore

    /** 기록을 파일에 남기지 못했을 때 알려 줄 말. 화면이 띄운다. */
    val historyProblem = historyStore.problem
    val settings = DesktopSettings(dataDir.resolve(SETTINGS_FILE), cipher, io)

    /** 제목을 짓는 AI. 요청할 때마다 그때의 설정(엔진·모델·키)을 읽는다. */
    val namer: PhotoNamer = namer ?: SettingsNamer(settings)

    /** 사용자가 고친 이름에서 이름 규칙을 찾는다. 제목을 짓는 것과 같은 엔진을 쓴다. */
    val ruleLearner: RuleLearner = ruleLearner ?: SettingsRuleLearner(settings)

    // ── 화면 로직. 폰 앱과 같은 것을 쓴다. ─────────────────────

    fun galleryModel() = GalleryViewModel(media, settings)

    /** 고른 사진([session])의 미리보기. 만들자마자 분석(AI 요청)이 시작된다. */
    fun previewModel(session: PreviewSession) = PreviewViewModel(
        session.photos, namer, images, media, history, session.rules, session.extraInstruction,
        zone = zone, workScope = scope, notice = session.notice,
        titleRules = session.titleRules, learner = ruleLearner, ruleStore = settings,
    )

    fun historyModel() = HistoryViewModel(media, history, scope)

    fun settingsModel() = SettingsModel(settings, sendTo, scope, dataDir)

    /** 진행 중인 일(이름 바꾸기·되돌리기·저장)이 모두 끝나기를 기다린다. 창을 닫을 때 쓴다. */
    suspend fun awaitWork() {
        while (true) {
            val running = scope.coroutineContext.job.children.filter { it.isActive }.toList()
            if (running.isEmpty()) return
            running.joinAll()
        }
    }

    fun close() = scope.cancel()

    companion object {
        const val SETTINGS_FILE = "settings.json"
        const val HISTORY_FILE = "history.jsonl"
    }
}
