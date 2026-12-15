package com.photorenamer.app.testing

import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.photorenamer.app.App
import com.photorenamer.app.ai.PhotoNamer
import com.photorenamer.app.learn.RuleLearner
import com.photorenamer.app.media.ImageSource
import com.photorenamer.app.settings.SettingsRepository
import java.io.File

/**
 * 화면 흐름 테스트용 앱. 기기 없이는 쓸 수 없는 것만 바꿔 끼운다:
 * - 설정: 폰의 키 저장소 대신 테스트용 암호화를 쓰고, 테스트마다 새 파일에 저장한다.
 * - 사진 읽기: 이미지를 풀지 않고 주소만 넘긴다.
 * - 제목 엔진·규칙 엔진: 네트워크로 나가지 않고 정해 둔 답을 준다.
 * 갤러리 연동·원본 찾기·사본 저장·기록은 진짜 그대로다.
 */
class TestApp : App() {
    override val settings: SettingsRepository by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create { File(cacheDir, "test-settings.preferences_pb") }, ReverseBase64Cipher())
    }
    override val images: ImageSource = FakeImageSource()

    /** 사진 주소 → 제목. 없는 주소는 [defaultTitle]. */
    val titles = HashMap<String, String>()
    var defaultTitle = "모임 안내"
    override val namer: PhotoNamer = FakeNamer { uri -> result(titles[uri] ?: defaultTitle) }

    /** 다른 앱이 읽을 권한을 함께 넘겨주지 않은 것으로 칠 주소. 비어 있으면 모두 권한과 함께 온 것이다. */
    val sharedWithoutReadAccess = HashSet<String>()
    override fun sharedWithReadAccess(uri: Uri): Boolean = uri.toString() !in sharedWithoutReadAccess

    /** 고친 이름에서 규칙을 찾는 엔진. 답은 테스트가 정한다(기본은 "찾은 규칙 없음"). */
    val learner = FakeRuleLearner()
    override val ruleLearner: RuleLearner get() = learner
}
