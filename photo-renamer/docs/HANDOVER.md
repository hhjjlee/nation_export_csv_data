# 사진 이름 정리 — 인수인계 (2026-12-16 기준)

이 문서 하나로 다음 사람(또는 새 대화)이 이어서 일할 수 있게 적었습니다.
자세한 사용법은 [안드로이드 README](../README.md)와 [윈도우 README](../desktop/README.md), 설계와 검토 기록은 설계 문서
([v1.0](../../docs/superpowers/specs/2026-12-15-photo-renamer-design.md),
[v1.1](../../docs/superpowers/specs/2026-12-15-photo-renamer-share-in-design.md),
[윈도우 11용](../../docs/superpowers/specs/2026-12-16-photo-renamer-windows-design.md))에 있습니다.

## 1. 한눈에

| 항목 | 내용 |
|---|---|
| 무엇 | 사진 내용을 AI가 보고 파일 이름을 바꿔 주는 개인용 앱. **안드로이드용**과 **윈도우 11용** 두 가지 |
| 지금 상태 | 안드로이드 **v1.1.0 완성, APK 전달함**(실제 폰에서는 한 번도 돌려 보지 못함). 윈도우 **1.0.0 완성, GitHub 윈도우 서버에서 실행 파일을 만들어 올려 둠**(사람이 실제 윈도우에서 눌러 보지는 못함) |
| 코드 위치 | 저장소 `hhjjlee/nation_export_csv_data`(공개), 폴더 `photo-renamer/` |
| 브랜치 | `claude/blissful-keller-kqiezz` — **기본 브랜치 `master`에는 이 앱이 없음**(PR 없음) |
| 마지막 기능 커밋 | 안드로이드 `5b35ff6`, 윈도우 `5607317` |
| 다음 일 | 정해진 것 없음. 소유자가 실제로 써 보고 주는 이야기를 기다림(8장, 9장) |

새 대화에서 이어 가려면 먼저 이 브랜치를 가져와야 합니다.
`git fetch origin claude/blissful-keller-kqiezz && git checkout claude/blissful-keller-kqiezz`

## 2. 만든 것

| 버전 | 기능 |
|---|---|
| v1.0.0 | 갤러리에서 사진을 골라 → AI가 이름 제안 → 미리보기에서 고치고 확인 → 이름 바꾸기 → 기록에서 되돌리기. Gemini 기본, Claude 선택. 이름 모양 `핵심내용_날짜` |
| v1.1.0 | ① 다른 앱의 **공유**로 사진 넘겨받기 ② 이름 바꿀 때 뜨는 시스템 허용 창 건너뛰기(설정에서 켜고 끔) ③ 여러 장 한 번에 선택(전체·길게 눌러 끌기·날짜별·범위, 최대 100장) ④ 고친 이름에서 규칙을 배워 확인 후 저장(최대 20개) |

| 윈도우 1.0.0 | 같은 일을 PC에서. 폴더 열기·창에 끌어다 놓기·탐색기 '보내기'로 사진을 받고, 미리보기에서 확인하면 **제자리에서 이름만** 바꿈. 기록에서 되돌리기, 규칙 학습, Gemini 기본 + Claude 선택. 폰과 PC는 설정·규칙·기록을 따로 가짐 |

앱 정보: 안드로이드 `com.photorenamer.app`, versionCode 2, minSdk 30(Android 11), targetSdk 36.
윈도우 `PhotoRenamer.exe`(설치 없이 폴더째 실행, 자바 포함, x64 — ARM 윈도우 11에서도 돎).

## 3. 사용자가 정한 것 (바꾸려면 다시 물어볼 것)

- 다루는 파일은 **사진·스크린샷·이미지만**.
- **직접 골라서** 바꾼다. 미리보기에서 확인을 눌러야만 이름이 바뀐다.
- AI는 **Gemini 기본 + Claude 선택**. API 키는 앱 설정에 넣는다.
- 규칙 학습은 **자동으로 찾되, 확인한 것만 저장**.
- **PR 만들지 않기.** 안드로이드 APK는 대화에서 파일로 전달(릴리스에 올리지 않음).
- 윈도우용: 확인은 **GitHub의 윈도우 서버**에서(저장소가 공개라 무료, 빌드 기록도 공개).
  실행 파일은 **릴리스**로 올린다(2026-12-16 사용자 승인). 로그인 없이 받는 주소가 필요해서다. 저장소가 공개라 주소를 아는 사람은 누구나 받을 수 있다.
- 일하는 방식: 설명은 한국어로, 물어볼 때는 누를 수 있는 카드로, 그림·표를 곁들여서.

절대 일어나면 안 되는 것:

- 사용자가 확인하지 않았는데 이름이 바뀌거나 사본이 저장되는 것
- 넘겨받은 사진과 **다른 사진**의 이름이 바뀌는 것(확실하지 않으면 사본으로 저장)
- 이 앱의 내부 파일이 갤러리로 복사되는 것
- 확인하지 않은 규칙이 저장·적용되는 것, 규칙을 찾으려고 사진을 다시 AI에 보내는 것
- API 키나 서명 키가 저장소에 올라가는 것(저장소가 공개임)

## 4. 코드 구조

모듈이 셋입니다(윈도우용을 만들면서 나눴습니다).

| 모듈 | 무엇 | 본 코드 / 테스트 |
|---|---|---|
| `core` | 폰과 PC가 함께 쓰는 부분(순수 Kotlin/JVM). 꾸러미 이름은 그대로 `com.photorenamer.app.*` | 약 2,500줄 / 3,000줄 |
| `app` | 안드로이드 앱. `core`에 기대고, 안드로이드에 묶인 부분만 가짐 | 약 3,400줄 / 5,400줄 |
| `desktop` | 윈도우 앱(`com.photorenamer.desktop`). Compose Multiplatform 1.13.0 | 약 4,100줄 / 3,200줄 |

아래 표에서 "아니오"인 것은 `core/src/main/kotlin/com/photorenamer/app/`에, "예"·"일부"의 안드로이드 쪽은 `app/src/main/java/com/photorenamer/app/`에 있습니다.

| 폴더 | 하는 일 | 안드로이드에 묶임 |
|---|---|---|
| `naming` | 제목 정리, 날짜, 확장자, 중복 번호 | 아니오 |
| `ai`, `claude`, `gemini` | AI에 보낼 지시문, 요청·응답 | 아니오 |
| `net` | 오류 분류, 다시 시도 | 아니오 |
| `rename` | 제안 흐름, 이름 바꾸기·되돌리기 실행, 결과 문구 | 아니오 |
| `learn` | 고친 이름 가려내기, 규칙 찾기, 규칙 목록 | 아니오 |
| `media` | 갤러리 조회·이름 변경(MediaStore), 이미지 줄이기 | 일부 |
| `share` | 넘겨받은 주소 추리기, 원본 찾기, 사본 저장 | 예 |
| `settings` | 설정 저장, API 키 암호화(Android Keystore) | 예 |
| `history` | 바꾼 기록(Room) | 예 |
| `ui` | 화면 전부(Compose) | 예 |

"아니오"인 폴더에는 `android` import가 하나도 없습니다(`core`는 안드로이드 없이 컴파일됩니다).
`core`에는 화면에 묶이지 않는 화면 로직(`ui/…ViewModel`)과 저장소의 약속(`history`, `settings`의 인터페이스)도 들어 있습니다.

윈도우 쪽(`desktop/src/main/kotlin/com/photorenamer/desktop/`):

| 폴더·파일 | 하는 일 |
|---|---|
| `files` | 파일을 가리키는 표시(`FileRef`: 폴더+이름+만든 시각+크기), 폴더 읽기·제자리 이름 바꾸기(`FolderGateway`), 윈도우가 받지 않는 이름 거르기, 촬영 시각·회전 읽기, 그림 줄이기, 작은 그림 |
| `store` | 저장 위치(`%APPDATA%\PhotoRenamer`), 설정(`settings.json`), 기록(`history.jsonl`, 한 줄씩 덧붙임), API 키 암호화(DPAPI) |
| `shell` | 받은 것 추리기(`Intake`), 한 창만 뜨기(`SingleInstance`), 탐색기 '보내기' 바로 가기(`SendTo`, `ShellLinks`), 시작 순서(`Launch`), 윈도우의 원래 명령줄 읽기(`WindowsProcess`) |
| `ui` | 화면 전부와 화면 사이 이동(`App.kt`) |
| `AppGraph.kt` · `Main.kt` · `SelfCheck.kt` | 조립, 창 띄우기, 실행 파일의 자기 점검(`--self-check=<결과 파일>`) |

## 5. 빌드와 테스트

```bash
cd photo-renamer
export ANDROID_HOME=/opt/android-sdk
./gradlew --no-daemon :core:test :desktop:test :app:testDebugUnitTest   # 테스트 790개(공용 285 + 윈도우 204 + 안드로이드 301)
./gradlew --no-daemon :app:assembleRelease        # 서명 속성이 있을 때만 서명됨
./gradlew --no-daemon -PdesktopOnly :core:test :desktop:test            # Android SDK 없이 윈도우 쪽만
./gradlew --no-daemon -PdesktopOnly :desktop:createDistributable        # 실행 폴더(윈도우에서 돌려야 .exe가 나옴)
```

윈도우 쪽은 푸시할 때마다 `.github/workflows/photo-renamer-windows.yml`이 Windows Server 2025(x64)와
Windows 11(ARM64)에서 테스트를 돌리고, x64에서 실행 파일을 만들어 **만든 실행 파일의 자기 점검**을 두 곳에서 실행한 뒤
`PhotoRenamer-windows-x64`라는 이름으로 올립니다(90일 보관). 이 클라우드 환경에서는 그 산출물을 내려받을 수 없습니다(막혀 있음).

- 도구 버전: JDK 21, Gradle 9.9.3, AGP 9.5.3, Kotlin 2.5.0, compileSdk 37.2.
- 테스트는 기기 없이 JVM에서 돕니다(Robolectric 4.18.1, 가짜 서버, 가짜 갤러리).
  화면 그림은 `app/build/outputs/roborazzi/`에 생기며 **눈으로 보는 용도**입니다(자동 비교 안 함).
- 일하는 순서: 실패하는 테스트를 먼저 쓰고 → 고치고 → 전체 테스트. 고친 곳을 일부러
  망가뜨려 테스트가 잡는지도 봤습니다.

겪어서 알게 된 것:

- Gradle이 예전 결과를 다시 쓰면 실패가 가려집니다. 확인할 때는 `--rerun`을 붙일 것.
- 대화 상자(AlertDialog) 안에 글 입력칸을 넣으면 화면 테스트가 끝나지 않습니다. 그래서 규칙 고치기는 줄 안에서 합니다.
- 테스트에서 같은 가짜 객체를 반복해서 쓰면 뒤쪽 경우가 엉뚱하게 통과합니다. 경우마다 새로 만들 것.
- Robolectric에는 "이 주소를 읽을 권한을 받았는가"를 흉내 내는 기능이 없습니다. 그래서 `App.sharedWithReadAccess`를 테스트에서 바꿔 끼웁니다.
- 이 클라우드 환경에서는 Maven Central이 큰 파일을 막을 때가 있어 미러 설정이 필요했습니다(부록).
- (윈도우) 자바가 `main`에 건네주는 실행 인자는 시스템 글자표를 거쳐 와서 한글·이모지가 물음표로 깨질 수 있습니다. 실행 파일로 떴을 때는 윈도우의 원래 명령줄을 읽습니다(`shell/WindowsProcess.kt`).
- (윈도우) 영문 윈도우에서는 한글 경로에 `.lnk`를 만드는 흔한 방법(WScript.Shell)이 실패합니다. 그래서 윈도우의 기능(IShellLinkW)을 직접 부릅니다(`shell/ShellLinks.kt`).
- (윈도우) 화면 테스트가 그린 그림은 `desktop/build/shots/`에 생깁니다. 바탕이 투명하니 볼 때는 밝은 바탕 위에 올려 볼 것.
- `:app:kspDebugKotlin`이 "Number of loaded files in snapshots differs"로 실패하면 코드 문제가 아니라 묵은 캐시입니다. `app/build/kspCaches/debug`를 지우면 됩니다.

## 6. 새 대화에서는 사라지는 것 (중요)

작업한 컴퓨터는 임시라서 아래는 저장소에 없습니다.

| 사라지는 것 | 어떻게 할지 |
|---|---|
| **릴리스 서명 키** | 저장소에 올리지 않았습니다. 소유자에게 `photo-renamer-signing-key.zip`으로 전달했습니다(키 파일, 값이 적힌 글, 설명). **새 키를 만들지 말고** 소유자에게 올려 달라고 할 것. 다른 키로 서명하면 기존 앱 위에 덮어 설치가 안 됩니다. 인증서 SHA-256은 `f67e7eb59a87b307…`로 시작 |
| 서명 속성 | `~/.gradle/gradle.properties`에 `photorenamer.keystore`, `photorenamer.keystore.password`, `photorenamer.key.alias`, `photorenamer.key.password` 네 개를 다시 적어야 함 |
| Android SDK | `/opt/android-sdk`에 손으로 설치했습니다(platforms `android-37.2`, build-tools `36.0.0`·`37.0.0`, cmdline-tools). 환경에 설치 스크립트는 없고, 내려받는 곳 `dl.google.com`은 허용돼 있음 |
| 보조 스크립트 | 테스트 요약, APK 검사, 보고서 만들기, 망가뜨려 보기 스크립트는 임시 폴더에만 있었습니다. 꼭 필요한 것은 부록에 적음 |
| 전달한 파일 | `photo-renamer-v1.1.0.apk`(31.5MB, SHA-256 `e8fe7608…da9018`)와 전달 보고서는 소유자에게 보냈음 |

## 7. 확인하지 못한 것

기기가 없어서 아래는 전혀 확인하지 못했습니다. 전체 목록은 README의 "검증 범위"에 있습니다.

- 실제 폰에서의 설치, 권한 창, 이름 바꾸기
- 삼성 갤러리·구글 포토·카카오톡 등이 사진을 어떤 주소로 넘기는지
- "미디어 관리 허용"을 켰을 때 허용 창이 정말 생략되는지
- Android 11~15(테스트는 16 흉내, 한 건만 13)
- 실제 AI 서버의 응답과 규칙의 품질

알고도 고치지 않은 것(설계 문서 v1.1의 12장):

- 넘겨받은 사진을 "사진인지 확인"할 때와 "복사"할 때 따로 읽고, 크기 제한이 없음
- 넘겨받는 중에 화면이 새로 만들어지면 "확인하는 중"에서 멈출 수 있음
- Android 11에서 사본을 만드는 도중 앱이 꺼지면 그 저장이 실패로 남을 수 있음

## 8. 써 본 뒤 들어올 만한 이야기와 볼 곳

| 들어올 이야기 | 볼 곳 |
|---|---|
| 공유할 때마다 "직접 보낸 사진이 맞나요?"가 뜬다 | 읽을 권한이 함께 넘어온다는 가정이 그 폰에서 틀린 것. `App.sharedWithReadAccess`, `share/SharedIntents.kt`의 `unvouched` |
| 넘겨받은 사진이 원본이 아니라 늘 사본으로 저장된다 | `share/SharedPhotos.kt`의 원본 찾기 세 단계 |
| 허용 창이 계속 뜬다 | `ui/ConsentSkip.kt`, `ui/WriteConsent.kt` |
| 끌어서 고르기가 어색하다 | `ui/gallery/Selection.kt`, `GalleryScreen.kt` |
| 엉뚱한 규칙이 나온다 | `learn/RulePrompt.kt`(지시문), `learn/TitleCorrections.kt`(고친 것 가려내기) |

## 9. 윈도우 11용 (2026-12-16 완성)

"이 어플을 윈도우 11 용으로 만들어줘."라는 요청으로 만들었습니다. 사용법·제약·확인 범위는
[윈도우 README](../desktop/README.md), 설계와 만들면서 내린 판단은
[설계 문서](../../docs/superpowers/specs/2026-12-16-photo-renamer-windows-design.md)(12장)에 있습니다.

소유자가 정한 것: 사진·이미지만 / 폴더 열기 + 끌어다 놓기 + 탐색기 '보내기' / 미리보기에서 확인해야 바뀜,
제자리에서 이름만 / 기록에서 되돌리기, 규칙 학습 / Gemini 기본 + Claude 선택 / 폰과 PC는 따로 /
확인은 GitHub 윈도우 서버에서.

절대 일어나면 안 되는 것(윈도우): 확인 없이 이름이 바뀌는 것, 확인한 것과 다른 파일이 바뀌는 것,
있는 파일을 덮어쓰는 것, 파일이 다른 폴더로 옮겨지거나 내용이 바뀌는 것, 버튼을 누르기 전에 사진이 AI로 가는 것,
API 키가 암호화되지 않은 채 디스크에 남는 것.

내려받는 곳: 릴리스 `photo-renamer-windows-v1.0.0`의 `PhotoRenamer-windows-x64.zip`
(로그인 없이 받는 고정 주소, 사라지지 않음). 로그인해서 받으려면 Actions → 초록색 실행 → Artifacts(90일 보관)에도 같은 것이 있습니다.
`photo-renamer/` 아래를 고쳐 푸시하면 두 윈도우에서 다시 확인하고, 통과하면 release 작업이 같은 태그의 zip을 새것으로 바꿔 답니다
(워크플로의 `release` 작업, 브랜치 `claude/blissful-keller-kqiezz`에서만 동작).

확인하지 못한 것(전체 목록은 윈도우 README): 사람이 실제 윈도우에서 눌러 보는 것 전부(끌어다 놓기, '보내기' 메뉴),
한국어 윈도우, 실제 AI 서버, 일반 x64 윈도우 11 PC(x64는 Server 2025에서, 윈도우 11은 ARM 서버에서 확인).

써 본 뒤 들어올 만한 이야기와 볼 곳:

| 들어올 이야기 | 볼 곳 |
|---|---|
| 실행해도 아무 창도 안 뜬다 | 프로그램 폴더 경로에 시스템 글자표 밖의 글자가 있는지(README "알려진 제약"). `PhotoRenamer.exe --self-check=파일`의 결과를 받아 볼 것 |
| '보내기'로 넘긴 사진이 안 보인다 / 일부만 보인다 | `shell/WindowsProcess.kt`(원래 명령줄), `shell/Intake.kt`(추리기, 100장), `shell/SingleInstance.kt`(떠 있는 창에 넘기기) |
| '보내기' 메뉴에 항목이 안 생긴다 | `shell/SendTo.kt`, `shell/ShellLinks.kt`. 윈도우 11은 "더 많은 옵션 표시" 안에 있음 |
| 되돌리기가 "파일 없음"이라고 한다 | `files/FolderGateway.kt`의 `find`(같은 폴더에서 만든 시각+크기가 같은 파일이 정확히 하나일 때만 찾음) |
| 이름이 안 바뀌는 사진이 있다 | 결과 창에 적힌 이유. `files/WindowsNames.kt`(예약 이름·긴 경로), `FolderGateway.rename` |
| 사진이 많은 폴더에서 느리다 | `files/FolderGateway.kt`의 목록 읽기, `files/Thumbnails.kt` |
| 키를 저장했는데 다시 넣으라고 한다 | `store/Dpapi.kt`, `store/DesktopSettings.kt`(다른 윈도우 계정·PC에서는 풀리지 않음) |
| 아이폰 사진(HEIC)이 안 된다 | 알고 둔 제약. 읽으려면 그림 해석기를 더해야 함(`files/Pictures.kt`) |

## 부록: 이 환경에서 쓴 설정

Maven Central이 큰 파일을 막을 때 쓰는 Gradle 초기 설정입니다.
`-I 파일경로`로 붙여 씁니다.

```kotlin
val mirror = "https://maven-central.storage-download.googleapis.com/maven2/"

beforeSettings {
    pluginManagement.repositories { maven { name = "MavenCentralGoogleMirror"; url = uri(mirror) } }
    dependencyResolutionManagement.repositories { maven { name = "MavenCentralGoogleMirror"; url = uri(mirror) } }
}

allprojects {
    tasks.withType<Test>().configureEach {
        // Robolectric이 테스트 중에 내려받는 Android 런타임도 같은 미러에서 받는다.
        systemProperty("robolectric.dependency.repo.url", mirror.trimEnd('/'))
        systemProperty("robolectric.dependency.repo.id", "maven-central-google-mirror")
    }
}
```

테스트 결과는 `app/build/test-results/testDebugUnitTest/TEST-*.xml`에 생깁니다.
파일마다 `tests`, `failures`, `errors`, `skipped` 값을 더하면 전체 수가 나옵니다
(2026-12-15 기준 582 / 0 / 0 / 0. 그 뒤 일부가 `core`로 옮겨져, 2026-12-16 기준 `core` 285 + `app` 301).
`core/build/test-results/test/`, `desktop/build/test-results/test/`도 같은 모양입니다.

릴리스 APK를 내보내기 전에 본 것: 서명 검증(`apksigner verify`), v1.0.0과 같은 인증서인지,
버전(코드 2, 1.1.0), 권한 목록, 공유 받기 설정, 키·설정 파일이 APK에 섞여 들어가지 않았는지.
