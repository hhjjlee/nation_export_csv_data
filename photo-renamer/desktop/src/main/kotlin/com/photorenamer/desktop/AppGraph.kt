package com.photorenamer.desktop

import com.photorenamer.app.ai.PhotoNamer
import com.photorenamer.app.ai.SettingsNamer
import com.photorenamer.app.history.HistoryStore
import com.photorenamer.app.learn.RuleLearner
import com.photorenamer.app.learn.SettingsRuleLearner
import com.photorenamer.app.media.ImageSource
import com.photorenamer.app.settings.SecretCipher
import com.photorenamer.desktop.files.DesktopImageEncoder
import com.photorenamer.desktop.files.ExifMetaReader
import com.photorenamer.desktop.files.FolderGateway
import com.photorenamer.desktop.files.PhotoMetaReader
import com.photorenamer.desktop.files.Thumbnails
import com.photorenamer.desktop.shell.SendTo
import com.photorenamer.desktop.store.DesktopSettings
import com.photorenamer.desktop.store.JsonHistoryStore
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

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
) {
    /** 화면을 닫아도 끝까지 가야 하는 일(이름 바꾸기·되돌리기·규칙 저장)에 쓴다. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val meta: PhotoMetaReader = ExifMetaReader(zone)
    val media = FolderGateway(meta, io)
    val images: ImageSource = DesktopImageEncoder(media, meta, io = io)
    val thumbnails = Thumbnails(media, meta, io = io)
    val history: HistoryStore = JsonHistoryStore(dataDir.resolve(HISTORY_FILE), io)
    val settings = DesktopSettings(dataDir.resolve(SETTINGS_FILE), cipher, io)

    /** 제목을 짓는 AI. 요청할 때마다 그때의 설정(엔진·모델·키)을 읽는다. */
    val namer: PhotoNamer = namer ?: SettingsNamer(settings)

    /** 사용자가 고친 이름에서 이름 규칙을 찾는다. 제목을 짓는 것과 같은 엔진을 쓴다. */
    val ruleLearner: RuleLearner = ruleLearner ?: SettingsRuleLearner(settings)

    fun close() = scope.cancel()

    companion object {
        const val SETTINGS_FILE = "settings.json"
        const val HISTORY_FILE = "history.jsonl"
    }
}
