# 사진 이름 정리 윈도우 11용 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 폰 앱과 같은 흐름(고르기 → 제안 → 확인 → 이름 바꾸기 → 되돌리기)을 윈도우 11에서 압축만 풀어 실행하는 프로그램으로 만든다.

**Architecture:** `photo-renamer/`를 `core`(폰·PC 공용, Kotlin/JVM) · `app`(안드로이드) · `desktop`(윈도우, Compose Desktop)으로 나눈다. `app`에 있던 안드로이드에 묶이지 않은 코드는 내용을 바꾸지 않고 `core`로 옮기고, `desktop`은 `core`의 인터페이스(`MediaGateway`, `ImageSource`, `HistoryStore`, `SettingsSource`, `TitleRuleStore`)를 윈도우 방식으로 구현한 뒤 화면을 얹는다.

**Tech Stack:** Kotlin 2.5.0, Gradle 9.9.3, JDK 21(실행)·JVM 17(core 바이트코드), Compose Multiplatform Desktop(Material 3), kotlinx.coroutines·serialization, OkHttp, metadata-extractor(촬영 시각·회전), JNA(DPAPI), JUnit 4, GitHub Actions(`windows-latest`, `windows-11-arm`).

**Spec:** `docs/superpowers/specs/2026-12-16-photo-renamer-windows-design.md`

## Global Constraints

- 미리보기에서 확인하기 전에는 어떤 파일 이름도 바뀌지 않는다. 버튼을 누르기 전에는 어떤 사진도 AI로 가지 않는다.
- 이름 바꾸기는 같은 폴더 안에서만, 덮어쓰지 않고(`Files.move`에 `REPLACE_EXISTING`을 쓰지 않는다), 대소문자를 구분하지 않고 겹침을 본다.
- 확인한 파일이 아닌 파일은 건드리지 않는다: 표시(만든 시각 + 크기)가 맞는 파일이 하나일 때만 같은 파일로 본다.
- 한 번에 100장까지(`GalleryViewModel.MAX_SELECTION`).
- 읽는 형식: JPEG, PNG, GIF, BMP, WebP. HEIC·AVIF는 목록에만 보인다.
- 전체 경로는 259자를 넘기지 않는다. 예약 이름(`CON`, `PRN`, `AUX`, `NUL`, `COM1`–`COM9`, `LPT1`–`LPT9`, 확장자가 붙어도)은 받지 않는다.
- 데이터 위치: `%APPDATA%\PhotoRenamer\`(`settings.json`, `history.json`). 윈도우가 아니면 `~/.config/photo-renamer/`.
- API 키는 DPAPI로 암호화한 글로만 디스크에 쓴다. DPAPI를 쓸 수 없는 곳에서는 디스크에 쓰지 않는다.
- 옮기는 코드는 패키지 이름(`com.photorenamer.app.*`)과 내용을 그대로 둔다. 옮긴 뒤 `:core:test` + `:app:testDebugUnitTest`의 합은 582개.
- 새 코드의 패키지는 `com.photorenamer.desktop`. 사용자에게 보이는 글은 한국어, 폰 앱의 문구를 따른다.
- 실행 파일 이름은 `PhotoRenamer.exe`(영문), 창 제목은 "사진 이름 정리". x64.
- 새 동작은 실패하는 테스트를 먼저 쓴다. 키·서명 파일은 저장소에 올리지 않는다. PR·릴리스는 만들지 않는다.
- 명령은 `photo-renamer/`에서: `./gradlew --no-daemon -I <미러 설정> …`(이 환경), 서버에서는 `-PdesktopOnly`.

## Review Focus

1. 사진이 수천 장인 폴더를 열 때 → 창이 멈추지 않고 "읽는 중"을 보이다가 목록이 뜬다. (Task 3: `listPhotos`가 넘겨받은 dispatcher에서만 파일을 읽는지 테스트)
2. 다른 프로그램이 열어 둔 파일·읽기 전용 파일·권한 없는 폴더 → 그 한 장만 이유와 함께 실패, 나머지는 계속. (Task 3: `rename_whenTheFileCannotBeMoved_reportsWhyAndLeavesItAlone`)
3. 한글·이모지·공백이 든 폴더와 파일 이름, 259자에 가까운 경로 → 주소가 깨지지 않고 왕복한다. (Task 3: `FileRefTest.roundTrips_namesWithKoreanEmojiAndSeparators`, `rename_whenThePathWouldBeTooLong_refuses`)
4. 설정·기록 파일이 깨졌거나 비어 있음 → 치워 두고(`*.bad`) 빈 상태로 시작, 앱은 뜬다. (Task 5)
5. 미리보기를 본 뒤 탐색기에서 그 파일을 지우거나 이름을 바꿈 → 건드리지 않고 "찾을 수 없음"/"그대로 둠". (Task 3: `find_afterAnotherProgramRenamedTheFile_stillFindsItByItsMark`, `find_whenTwoFilesShareTheMark_returnsNull`)

---

### Task 1: 뼈대 — `core`·`desktop` 모듈, 빈 창, 윈도우 서버

**Files:**
- Modify: `photo-renamer/settings.gradle.kts`, `photo-renamer/build.gradle.kts`, `photo-renamer/gradle/libs.versions.toml`, `.github/workflows/photo-renamer-windows.yml`
- Create: `photo-renamer/core/build.gradle.kts`, `photo-renamer/desktop/build.gradle.kts`, `photo-renamer/desktop/src/main/kotlin/com/photorenamer/desktop/Main.kt`, `…/desktop/ui/Theme.kt`
- Test: `photo-renamer/desktop/src/test/kotlin/com/photorenamer/desktop/ui/WindowSmokeTest.kt`

**Interfaces:**
- Produces: Gradle 모듈 `:core`(kotlin-jvm, `java-test-fixtures`, JVM 17), `:desktop`(kotlin-jvm + compose). `settings.gradle.kts`는 `-PdesktopOnly`가 있으면 `:app`을 넣지 않는다. `@Composable fun AppTheme(content: @Composable () -> Unit)`.

- [ ] Step 1: `WindowSmokeTest.appTheme_drawsKoreanText` — Compose 데스크톱 화면 테스트로 `AppTheme { Text("사진 이름 정리") }`를 그리고 `onNodeWithText("사진 이름 정리").assertIsDisplayed()`.
- [ ] Step 2: `:desktop:test` 실행 → 모듈이 없어 실패하는 것을 확인.
- [ ] Step 3: 모듈과 빌드 설정을 만든다. Compose Multiplatform 버전은 Kotlin 2.5.0과 맞는 것으로 정하고 `libs.versions.toml`에 적는다. `Main.kt`는 `application { Window(title = "사진 이름 정리") { AppTheme { … } } }`.
- [ ] Step 4: `:desktop:test` 통과, `:app:testDebugUnitTest`가 여전히 582개 통과.
- [ ] Step 5: 워크플로를 실제 작업으로 바꾼다: 두 러너에서 JDK 21 설치 → `./gradlew -PdesktopOnly :core:test :desktop:test`. 푸시해서 두 곳 모두 초록인지 로그로 확인.
- [ ] Step 6: Commit.

### Task 2: 공용 부분을 `core`로 옮기기

**Files:**
- Move(`app/src/main/java/com/photorenamer/app/` → `core/src/main/kotlin/com/photorenamer/app/`): `naming/*`, `ai/*`, `claude/*`, `gemini/*`, `net/*`, `model/*`, `learn/*`, `rename/*`, `media/{MediaGateway,ImageSizing,ImageTypes}.kt`, `history/HistoryStore.kt`, `settings/AppSettings.kt`, `ui/gallery/{Selection,GalleryViewModel}.kt`, `ui/preview/PreviewViewModel.kt`, `ui/history/HistoryViewModel.kt`
- Create: `core/…/settings/SettingsSource.kt`, `core/…/settings/SecretCipher.kt`(인터페이스만), `core/…/ui/ConsentRequest.kt`
- Modify: `app/…/settings/SecretCipher.kt` → `KeystoreCipher.kt`(구현만 남김), `app/…/settings/SettingsRepository.kt`(`SettingsSource` 구현), `app/…/ui/WriteConsent.kt`(`ConsentRequest` 정의 제거), `core/…/rename/ErrorMessages.kt`(`UserFacingError` 추가), `app/build.gradle.kts`(`implementation(project(":core"))`)
- Move tests(안드로이드·Robolectric을 쓰지 않는 것): `ai/{ClaudeNamer,GeminiNamer,NamingPrompt}Test`, `gemini/GeminiTestUtil`, `learn/{ClaudeRuleLearner,GeminiRuleLearner,RulePrompt,TitleCorrections,TitleRules}Test`, `media/ImageSizingTest`, `naming/*`, `net/*`, `rename/*`, `ui/{DaySections,EdgeScroll,HistoryViewModel,PreviewViewModel}Test` → `core/src/test/kotlin/…`; `testing/{Fakes,MainDispatcherRule}.kt` → `core/src/testFixtures/kotlin/…`
- Test: `core/src/test/kotlin/com/photorenamer/app/rename/ErrorMessagesTest.kt`

**Interfaces:**
- Produces:
  - `interface SettingsSource { val settings: Flow<AppSettings>; suspend fun apiKey(t: ApiKeyType): String? }` — `SettingsNamer`, `SettingsRuleLearner`, `GalleryViewModel`의 생성자 매개변수 형을 `SettingsRepository`에서 이것으로 바꾼다(유일한 내용 변경).
  - `class UserFacingError(val text: String, cause: Throwable? = null) : Exception(text, cause)` — `messageKo()`가 `text`를 그대로 돌려준다.
  - `interface SecretCipher { fun encrypt(plain: String): String; fun decrypt(enc: String): String }`, `class ConsentRequest(val uris: List<String>)`.
  - `core`는 `api`로 coroutines-core, serialization-json, okhttp, `androidx.lifecycle:lifecycle-viewmodel`을 내보낸다.

- [ ] Step 1: `ErrorMessagesTest.userFacingError_isShownAsWritten` — `UserFacingError("다른 프로그램이 쓰고 있어요.").messageKo() == "다른 프로그램이 쓰고 있어요."`. (지금은 `:app` 테스트 폴더에 두고 실패 확인)
- [ ] Step 2: `git mv`로 옮기고 연결점 넷을 고친다. `Fakes.kt`에 안드로이드에 묶인 것이 있으면 그 부분만 `app` 테스트에 남긴다.
- [ ] Step 3: `:core:test`와 `:app:testDebugUnitTest`를 `--rerun`으로 돌린다. 합이 582 + 1(새 테스트), 실패 0.
- [ ] Step 4: `:app:assembleDebug` 성공(안드로이드 빌드가 `core`를 묶는지).
- [ ] Step 5: 푸시해서 윈도우 두 곳에서 `:core:test` 초록 확인. Commit.

### Task 3: 파일 표시와 폴더 — `FileRef`, `FolderGateway`

**Files:**
- Create: `desktop/…/files/FileRef.kt`, `desktop/…/files/FolderGateway.kt`, `desktop/…/files/WindowsNames.kt`
- Test: `desktop/src/test/…/files/{FileRefTest,FolderGatewayTest,WindowsNamesTest}.kt`

**Interfaces:**
- Consumes: `MediaGateway`, `Photo`, `ImageTypes`, `UserFacingError`.
- Produces:
  - `data class FileRef(val folder: String, val name: String, val createdMs: Long, val size: Long) { fun encode(): String; companion object { fun decode(uri: String): FileRef? } }` — `Photo.uri`에 들어가는 글.
  - `data class PhotoMeta(val takenMs: Long?, val orientation: Int = 1)`, `fun interface PhotoMetaReader { fun read(file: Path): PhotoMeta }`(구현은 Task 4; 여기서는 가짜).
  - `object WindowsNames { const val MAX_PATH_CHARS = 259; fun refusal(folder: Path, name: String): String? }` — 받지 않을 이름이면 사용자에게 보일 이유, 아니면 null.
  - `class FolderGateway(meta: PhotoMetaReader, io: CoroutineDispatcher = Dispatchers.IO) : MediaGateway`
    - `sealed interface Source { data object None; data class Folder(val path: Path); data class Files(val paths: List<Path>) }`
    - `val source: StateFlow<Source>`, `fun show(source: Source)`, `fun pathOf(uri: String): Path?`(지금 그 파일이 있는 곳)
    - `listPhotos()`: `Folder`면 그 폴더 바로 안의 이미지(확장자가 `ImageTypes`에 있는 보통 파일), `Files`면 그 파일들. `shownMs` 내림차순. `folderKey` = 폴더의 절대 경로, `albumName` = 폴더 이름, `modifiedSec` = 수정 시각, `addedSec` = 만든 시각.
    - `find(uri)`: ① 이번 실행에서 바꾼 기억 ② 표시된 이름의 파일이 표시(만든 시각·크기)와 맞으면 그것 ③ 폴더에서 표시가 맞는 파일이 **정확히 하나**면 그것 ④ 아니면 null.
    - `namesInFolder(folderKey)`: 그 폴더의 모든 파일·폴더 이름(소문자).
    - `rename(uri, newName)`: `WindowsNames.refusal`이 있으면 `UserFacingError`. `Files.move(src, src.resolveSibling(newName))`(옵션 없음 → 있으면 `FileAlreadyExistsException`). `AccessDeniedException` → `UserFacingError("이 파일을 바꿀 권한이 없어요.")`, 그 밖의 `FileSystemException` → `UserFacingError("다른 프로그램이 쓰고 있거나 바꿀 수 없는 파일이에요.")`. 성공하면 기억을 고치고 실제 이름을 돌려준다.
    - `findById` → null, `findByName` → 빈 목록, `saveCopy` → `UnsupportedOperationException`(윈도우에서는 사본을 만들지 않는다).

- [ ] Step 1: `FileRefTest` — `roundTrips_namesWithKoreanEmojiAndSeparators`, `decode_ofSomethingElse_isNull`.
- [ ] Step 2: `WindowsNamesTest` — `reservedNames_withOrWithoutExtension_areRefused`(`con.jpg`, `NUL`, `Lpt1.png`), `ordinaryNames_areAccepted`(`context.jpg`, `com10.jpg`), `pathLongerThan259_isRefused`, `pathOfExactly259_isAccepted`.
- [ ] Step 3: `FolderGatewayTest`(임시 폴더) — `folder_listsOnlyImagesDirectlyInside_newestFirst`, `files_listsExactlyThoseFiles`, `find_afterRename_returnsTheNewName`, `find_afterAnotherProgramRenamedTheFile_stillFindsItByItsMark`, `find_whenTwoFilesShareTheMark_returnsNull`, `find_whenDeleted_returnsNull`, `namesInFolder_includesNonImagesAndFolders_lowercased`, `rename_neverOverwrites`, `rename_toAReservedName_refuses`, `rename_whenThePathWouldBeTooLong_refuses`, `rename_whenTheFileCannotBeMoved_reportsWhyAndLeavesItAlone`, `listPhotos_readsFilesOnlyOnTheGivenDispatcher`, 그리고 `RenameExecutor`와 함께: `undo_inALaterRun_restoresTheOldName`(게이트웨이를 새로 만들어 기억이 없는 상태에서 되돌리기).
- [ ] Step 4: 실패 확인 → 구현 → 통과 → 윈도우 두 곳 초록. Commit.

### Task 4: 사진 정보와 그림 — 촬영 시각·회전, AI용 그림, 작은 그림

**Files:**
- Create: `desktop/…/files/ExifMetaReader.kt`, `desktop/…/files/Pictures.kt`, `desktop/…/files/DesktopImageEncoder.kt`, `desktop/…/files/Thumbnails.kt`
- Test: `desktop/src/test/…/files/{ExifMetaReaderTest,PicturesTest,DesktopImageEncoderTest,ThumbnailsTest}.kt`, `desktop/src/test/…/testing/TestImages.kt`

**Interfaces:**
- Consumes: `PhotoMetaReader`, `FolderGateway.pathOf`, `ImageSizing.plan`, `ImageSource`, `EncodedImage`, `ImageUnreadable`.
- Produces:
  - `class ExifMetaReader(zone: ZoneId = ZoneId.systemDefault()) : PhotoMetaReader` — `DateTimeOriginal`을 그 시간대의 시각으로, `Orientation`(1–8)을 읽는다. 읽을 수 없으면 `PhotoMeta(null, 1)`.
  - `object Pictures { fun decode(file: Path, maxSide: Int, orientation: Int): BufferedImage }` — 긴 변이 `maxSide` 근처가 되게 줄여 읽고 바로 세운다. ImageIO가 못 읽으면 Skia로 읽는다. 둘 다 못 읽으면 `IOException`.
  - `class DesktopImageEncoder(gateway: FolderGateway, meta: PhotoMetaReader, maxSide: Int = 1024, quality: Float = 0.85f) : ImageSource` — 폰의 `BitmapImageEncoder`와 같은 결과(크기 계획, 흰 바탕, JPEG, Base64). 실패는 `ImageUnreadable`.
  - `class Thumbnails(gateway: FolderGateway, meta: PhotoMetaReader, side: Int = 256, capacity: Int = 400) { suspend fun load(uri: String): ImageBitmap? }` — 최근 것만 기억.
  - `TestImages`: `jpeg(w, h, exif = …)`, `png(w, h, transparent)`, `webp()` 바이트를 만드는 테스트 도구.

- [ ] Step 1: 테스트 — `takenTime_isReadInTheGivenZone`, `noExif_givesNoTakenTime`, `brokenFile_givesDefaults`; `decode_appliesEachOrientation`(1·3·6·8), `decode_ofWebp_works`, `decode_ofGarbage_throws`; `encoder_shrinksToMaxSide`, `encoder_cropsVeryTallImages`(1000×9000 → 세로 3000 구간), `encoder_putsTransparentOnWhite`, `encoder_outputHasNoExif`, `encoder_ofUnreadable_throwsImageUnreadable`, `encoder_afterRename_readsTheNewPath`; `thumbnail_isAtMostSidePixels`, `thumbnail_ofUnreadable_isNull`.
- [ ] Step 2: 실패 확인 → 구현 → 통과 → 윈도우 두 곳 초록. Commit.

### Task 5: 저장 — 위치, 기록, 설정, 키 암호화

**Files:**
- Create: `desktop/…/store/{AppDirs,JsonFiles,JsonHistoryStore,DesktopSettings,Dpapi}.kt`
- Test: `desktop/src/test/…/store/{AppDirsTest,JsonHistoryStoreTest,DesktopSettingsTest,DpapiTest}.kt`

**Interfaces:**
- Consumes: `HistoryStore`, `RenameRecord`, `SettingsSource`, `TitleRuleStore`, `TitleRules`, `AppSettings`, `SecretCipher`.
- Produces:
  - `object AppDirs { fun dataDir(env: (String) -> String?, osName: String, home: Path): Path }` — 윈도우: `%APPDATA%\PhotoRenamer`, 그 밖: `~/.config/photo-renamer`. 환경 변수 `PHOTO_RENAMER_DATA`가 있으면 그곳(테스트·자기 점검용).
  - `object JsonFiles { fun <T> read(file: Path, parse: (String) -> T): T?; fun write(file: Path, text: String) }` — 쓰기는 임시 파일 뒤 바꿔치기. 읽다 실패하면 `이름.bad`로 치우고 null.
  - `class JsonHistoryStore(file: Path) : HistoryStore` — id는 1부터 늘어남. `observeAll()`은 최신순.
  - `class DesktopSettings(file: Path, cipher: SecretCipher?) : SettingsSource, TitleRuleStore { suspend fun update(f: (AppSettings) -> AppSettings); suspend fun setApiKey(t: ApiKeyType, value: String?); val keepsKeys: Boolean }` — `cipher`가 null이면 키는 메모리에만. 키는 `0x21..0x7e` 글자만 남긴다. 규칙은 `TitleRules.sanitize`를 거친다. `consentHintSeen`은 저장하지 않는다.
  - `class DpapiCipher : SecretCipher`(JNA `Crypt32Util`), `fun platformCipher(osName: String = System.getProperty("os.name")): SecretCipher?`.

- [ ] Step 1: 테스트 — `windows_usesAppData`, `others_useDotConfig`, `override_wins`; `history_addThenReopen_keepsRecordsAndIds`, `history_setState_persists`, `history_brokenFile_isSetAsideAndStartsEmpty`, `history_clear_removesRecordsOnly`; `settings_roundTrip`, `settings_brokenFile_isSetAsideAndDefaultsApply`, `apiKey_isNeverWrittenInTheClear`(파일 글에 키가 없음), `apiKey_withoutCipher_isNotWrittenAtAll`, `apiKey_dropsInvisibleCharacters`, `apiKey_thatCannotBeDecrypted_readsAsMissing`, `rules_areAddedAndCapped`; `dpapi_roundTrips`와 `dpapi_outputDiffersFromInput`(윈도우에서만 돌고, 다른 곳에서는 `Assume`으로 건너뜀), `platformCipher_offWindows_isNull`.
- [ ] Step 2: 실패 확인 → 구현 → 통과 → 윈도우 두 곳에서 DPAPI 테스트가 **건너뛰지 않고** 통과했는지 로그로 확인. Commit.

### Task 6: 받기 — 실행 인자·끌어다 놓기, 한 창만, "보내기"

**Files:**
- Create: `desktop/…/shell/{Intake,SingleInstance,SendTo}.kt`
- Test: `desktop/src/test/…/shell/{IntakeTest,SingleInstanceTest,SendToTest}.kt`

**Interfaces:**
- Consumes: `ImageTypes`, `GalleryViewModel.MAX_SELECTION`, `FolderGateway.Source`.
- Produces:
  - `data class Intake(val source: FolderGateway.Source, val notImages: Int = 0, val overLimit: Int = 0) { val notice: String? }`, `fun intakeOf(paths: List<Path>): Intake` — 폴더 하나만 오면 `Folder`. 파일이 섞여 오면 이미지 파일만 `Files`(100장까지, 온 순서). 폴더와 파일이 함께 오면 파일만 받는다. 받을 것이 없으면 `None`.
  - `class SingleInstance(dir: Path) : Closeable { fun claim(onPaths: (List<String>) -> Unit): Boolean; fun handOver(paths: List<String>): Boolean }` — 처음 뜬 창이 `claim`으로 자리를 잡고(127.0.0.1의 임시 포트 + 그 포트와 임의의 열쇠를 적은 파일), 나중에 뜬 쪽은 `handOver`로 경로를 넘기고 끝낸다. 열쇠가 맞지 않는 연결은 버린다.
  - `class SendTo(sendToDir: Path, exe: Path, powershell: (script: String) -> Int) { fun installed(): Boolean; fun install(): Boolean; fun remove() }` — `sendToDir\사진 이름 정리.lnk`. `fun defaultSendTo(): SendTo?`(윈도우이고 실행 파일 경로를 알 때만).

- [ ] Step 1: 테스트 — `oneFolder_opensIt`, `imageFiles_areTakenInOrder`, `nonImages_areCounted`, `over100_keepsFirst100AndCountsTheRest`, `nothingUsable_isNone`, `notice_saysWhatWasLeftOut`; `secondInstance_handsItsPathsToTheFirst`, `staleFile_fromACrashedRun_isIgnored`, `connectionWithTheWrongKey_isDropped`; `install_runsPowershellWithTheLinkAndExe`, `remove_deletesTheLink`, 그리고 윈도우에서만 `install_createsARealShortcut`(실제 PowerShell).
- [ ] Step 2: 실패 확인 → 구현 → 통과 → 윈도우 두 곳 초록. Commit.

### Task 7: 화면 — 고르기

**Files:**
- Create: `desktop/…/AppGraph.kt`, `desktop/…/ui/{GalleryScreen,PhotoGrid,Messages}.kt`
- Test: `desktop/src/test/…/ui/GalleryScreenTest.kt`, `desktop/src/test/…/testing/{DesktopFakes,Shots}.kt`

**Interfaces:**
- Consumes: `GalleryViewModel`, `daySections`, `dayLabel`, `Thumbnails`, `FolderGateway`, `Intake`.
- Produces:
  - `class AppGraph(dataDir: Path, cipher: SecretCipher?, …)` — `media: FolderGateway`, `images`, `thumbnails`, `history`, `settings`, `namer`, `ruleLearner`, `scope`. 테스트는 부품을 바꿔 끼운다.
  - `@Composable fun GalleryScreen(vm: GalleryViewModel, graph: AppGraph, onPreview: (PreviewSession) -> Unit, onHistory: () -> Unit, onSettings: () -> Unit, pickFolder: () -> Path?)`.
  - 동작: [폴더 열기], 폴더 경로 표시, 날짜별 묶음(제목을 누르면 그날 전부), 클릭 = 고르기/풀기, Shift+클릭 = 마지막으로 누른 사진부터 범위, [전체 선택], "N장 선택", [N장 이름 제안받기](키가 없으면 설정으로 안내), 창에 끌어다 놓기 = `intakeOf` → `media.show` → 새로 읽기(파일이면 모두 선택).
  - `Shots.save(name)`: 화면을 `desktop/build/shots/<name>.png`로 남긴다(눈으로 보는 용도).

- [ ] Step 1: 테스트 — `emptyStart_asksToOpenAFolder`, `folder_showsPhotosGroupedByDay`, `click_selectsAndUnselects`, `shiftClick_selectsTheRange`, `dayTitle_selectsThatDay`, `selectAll_stopsAt100AndSaysSo`, `droppedFiles_areShownAllSelected_andNothingIsSentYet`(가짜 AI 호출 0회), `proposeWithoutKey_pointsToSettings`, `propose_handsTheSelectionToPreview`. 화면 그림: `gallery_empty`, `gallery_selected`.
- [ ] Step 2: 실패 확인 → 구현 → 통과 → 그림 확인. Commit.

### Task 8: 화면 — 미리보기, 결과, 규칙 제안

**Files:**
- Create: `desktop/…/ui/{PreviewScreen,ResultDialog}.kt`
- Test: `desktop/src/test/…/ui/PreviewScreenTest.kt`

**Interfaces:**
- Consumes: `PreviewViewModel`, `PreviewState`, `Phase`, `Learning`, `PreviewText`, `OutcomeText`.
- Produces: `@Composable fun PreviewScreen(vm: PreviewViewModel, graph: AppGraph, onBack: () -> Unit, onSettings: () -> Unit)` — 줄마다 작은 그림·지금 이름·새 이름(고칠 수 있음)·넣기/빼기·실패 사유·[다시 시도]. 아래에 [N장 이름 바꾸기]. `vm.consent`가 생기면 곧바로 허용으로 답한다(윈도우에는 허용 창이 없다). 결과 창에 바뀐 수·건너뛴 것·실패한 것, 그 아래 규칙 제안(체크 → [선택한 규칙 저장] / [저장 안 함]).

- [ ] Step 1: 테스트 — `analyzing_showsProgress_thenProposals`, `editingAName_changesTheFinalName`, `nothingChangesOnDisk_untilConfirm`(확인 전 폴더의 이름이 그대로), `confirm_renamesOnDisk_andShowsTheResult`, `failedItem_canBeRetried`, `wrongKey_pointsToSettings`, `correctedTitles_leadToRuleProposal_andOnlyCheckedOnesAreSaved`, `dismiss_savesNothing`. 화면 그림: `preview_ready`, `preview_done_rules`.
- [ ] Step 2: 실패 확인 → 구현 → 통과 → 그림 확인. Commit.

### Task 9: 화면 — 기록, 설정

**Files:**
- Create: `desktop/…/ui/{HistoryScreen,SettingsScreen,SettingsModel}.kt`
- Test: `desktop/src/test/…/ui/{HistoryScreenTest,SettingsScreenTest,SettingsModelTest}.kt`

**Interfaces:**
- Consumes: `HistoryViewModel`, `Batch`, `OutcomeText`, `DesktopSettings`, `SendTo`, `GeminiClient.listModels`, `CLAUDE_MODELS`, `TitleRules`.
- Produces:
  - `@Composable fun HistoryScreen(vm: HistoryViewModel, onBack: () -> Unit)` — 묶음별 목록, [되돌리기](묶음·한 건), [기록 지우기](파일은 그대로). 허용은 곧바로 답한다.
  - `class SettingsModel(settings: DesktopSettings, sendTo: SendTo?, scope: CoroutineScope)` — `state`, `saveKey`, `update`, `loadGeminiModels`, `setSendTo(on: Boolean)`, 규칙 더하기·고치기·지우기. 문구는 PC에 맞춘다("키를 저장하지 못했어요.").
  - `@Composable fun SettingsScreen(model: SettingsModel, onBack: () -> Unit)` — 엔진, 키(저장됨만 표시), 모델, 이름 모양·날짜, 추가 지시, 이름 규칙, "보내기" 메뉴, 키를 디스크에 두지 않는 곳에서는 그 안내.

- [ ] Step 1: 테스트 — `undoBatch_restoresNamesOnDisk`, `undoOfDeletedFile_marksItMissing`, `clear_removesRecords_notFiles`; `savedKey_isNeverShownAgain`, `engineAndPattern_arePersisted`, `rules_canBeAddedEditedRemoved`, `sendToSwitch_installsAndRemoves`, `sendToUnavailable_hidesTheSwitch`, `withoutCipher_saysKeysAreNotKept`. 화면 그림: `history`, `settings`.
- [ ] Step 2: 실패 확인 → 구현 → 통과 → 그림 확인. Commit.

### Task 10: 조립 — 창, 실행 인자, 자기 점검, 실행 파일

**Files:**
- Create: `desktop/…/ui/App.kt`, `desktop/…/SelfCheck.kt`
- Modify: `desktop/…/Main.kt`, `desktop/build.gradle.kts`(배포 설정), `.github/workflows/photo-renamer-windows.yml`
- Test: `desktop/src/test/…/ui/AppFlowTest.kt`, `desktop/src/test/…/SelfCheckTest.kt`

**Interfaces:**
- Consumes: 앞의 모든 것.
- Produces:
  - `@Composable fun App(graph: AppGraph, incoming: Flow<Intake>, pickFolder: () -> Path?)` — 화면 넷 사이의 이동. 미리보기에서 돌아오면 목록을 새로 읽는다.
  - `fun main(args: Array<String>)` — `--self-check=<파일>`이면 자기 점검만 하고 끝낸다. 아니면 `SingleInstance`로 한 창만 띄우고, 인자를 `intakeOf`로 받는다.
  - `object SelfCheck { fun run(report: Path): Int }` — 데이터 폴더 쓰기, 키 암호화 왕복(윈도우), 화면 한 장 그리기(Skia), 임시 폴더에서 이름 바꾸고 되돌리기. 항목마다 `OK`/`FAIL`을 적고, 모두 OK면 0.
  - 배포: `createDistributable` → `PhotoRenamer` 폴더. 서버(x64)에서 만든 뒤 `PhotoRenamer.exe --self-check=…`를 돌려 0인지 보고, 폴더를 `PhotoRenamer-windows-x64` 산출물로 올린다.

- [ ] Step 1: 테스트 — `wholeFlow_openFolder_propose_confirm_undo`(임시 폴더, 가짜 AI: 고르기 → 제안 → 확인 → 디스크에서 이름 확인 → 기록에서 되돌리기 → 원래 이름), `launchWithFiles_showsThemSelected`, `secondLaunch_isReceivedByTheOpenWindow`; `selfCheck_writesOneLinePerCheck_andReturnsZero`.
- [ ] Step 2: 실패 확인 → 구현 → 통과. 리눅스에서 `xvfb-run`으로 실제 창을 띄워 화면을 찍어 본다.
- [ ] Step 3: 서버에서 실행 파일을 만들고 자기 점검이 0으로 끝나는지 로그로 확인. Commit.

### Task 11: 문서와 전달

**Files:**
- Create: `photo-renamer/desktop/README.md`, `photo-renamer/docs/screens-windows.png`
- Modify: `photo-renamer/README.md`(윈도우 편 안내 한 단락), `photo-renamer/docs/HANDOVER.md`, 설계 문서(구현 결과 장)

- [ ] Step 1: 윈도우 README — 내려받기(GitHub 빌드 페이지 → 산출물), 압축 풀기, 처음 실행할 때의 경고, API 키, 사용법, 저장 위치, 알려진 제약, **확인한 것과 확인하지 못한 것**.
- [ ] Step 2: `:core:test :desktop:test :app:testDebugUnitTest` 전체를 `--rerun`으로 돌리고 수를 문서에 적는다. 서버 두 곳의 마지막 실행이 초록인지 확인.
- [ ] Step 3: 독립 검토 한 번(전체 변경) → 확인된 지적만 테스트 먼저 쓰고 고친다.
- [ ] Step 4: Commit, 사용자에게 내려받는 곳과 확인 범위를 알린다.
