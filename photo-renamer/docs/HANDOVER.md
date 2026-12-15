# 사진 이름 정리 — 인수인계 (2026-12-15 기준)

이 문서 하나로 다음 사람(또는 새 대화)이 이어서 일할 수 있게 적었습니다.
자세한 사용법은 [README](../README.md), 설계와 검토 기록은 설계 문서
([v1.0](../../docs/superpowers/specs/2026-12-15-photo-renamer-design.md),
[v1.1](../../docs/superpowers/specs/2026-12-15-photo-renamer-share-in-design.md))에 있습니다.

## 1. 한눈에

| 항목 | 내용 |
|---|---|
| 무엇 | 사진 내용을 AI가 보고 파일 이름을 바꿔 주는 개인용 안드로이드 앱 |
| 지금 상태 | **v1.1.0 완성, APK 전달함.** 실제 폰에서는 한 번도 돌려 보지 못함 |
| 코드 위치 | 저장소 `hhjjlee/nation_export_csv_data`(공개), 폴더 `photo-renamer/` |
| 브랜치 | `claude/blissful-keller-kqiezz` — **기본 브랜치 `master`에는 이 앱이 없음**(19커밋 앞서 있고 PR 없음) |
| 마지막 기능 커밋 | `5b35ff6` |
| 다음 일 | 윈도우 11용 만들기 — 요청만 받았고 **아직 시작하지 않음**(9장) |

새 대화에서 이어 가려면 먼저 이 브랜치를 가져와야 합니다.
`git fetch origin claude/blissful-keller-kqiezz && git checkout claude/blissful-keller-kqiezz`

## 2. 만든 것

| 버전 | 기능 |
|---|---|
| v1.0.0 | 갤러리에서 사진을 골라 → AI가 이름 제안 → 미리보기에서 고치고 확인 → 이름 바꾸기 → 기록에서 되돌리기. Gemini 기본, Claude 선택. 이름 모양 `핵심내용_날짜` |
| v1.1.0 | ① 다른 앱의 **공유**로 사진 넘겨받기 ② 이름 바꿀 때 뜨는 시스템 허용 창 건너뛰기(설정에서 켜고 끔) ③ 여러 장 한 번에 선택(전체·길게 눌러 끌기·날짜별·범위, 최대 100장) ④ 고친 이름에서 규칙을 배워 확인 후 저장(최대 20개) |

앱 정보: `com.photorenamer.app`, versionCode 2, minSdk 30(Android 11), targetSdk 36.

## 3. 사용자가 정한 것 (바꾸려면 다시 물어볼 것)

- 다루는 파일은 **사진·스크린샷·이미지만**.
- **직접 골라서** 바꾼다. 미리보기에서 확인을 눌러야만 이름이 바뀐다.
- AI는 **Gemini 기본 + Claude 선택**. API 키는 앱 설정에 넣는다.
- 규칙 학습은 **자동으로 찾되, 확인한 것만 저장**.
- **GitHub 릴리스에 올리지 않기, PR 만들지 않기.** APK는 대화에서 파일로 전달.
- 일하는 방식: 설명은 한국어로, 물어볼 때는 누를 수 있는 카드로, 그림·표를 곁들여서.

절대 일어나면 안 되는 것:

- 사용자가 확인하지 않았는데 이름이 바뀌거나 사본이 저장되는 것
- 넘겨받은 사진과 **다른 사진**의 이름이 바뀌는 것(확실하지 않으면 사본으로 저장)
- 이 앱의 내부 파일이 갤러리로 복사되는 것
- 확인하지 않은 규칙이 저장·적용되는 것, 규칙을 찾으려고 사진을 다시 AI에 보내는 것
- API 키나 서명 키가 저장소에 올라가는 것(저장소가 공개임)

## 4. 코드 구조

`app/src/main/java/com/photorenamer/app/` 아래입니다. 본 코드 약 5,800줄, 테스트 약 8,400줄.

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

"아니오"인 폴더에는 `android`·`androidx` import가 하나도 없습니다(2026-12-15에 확인).

## 5. 빌드와 테스트

```bash
cd photo-renamer
export ANDROID_HOME=/opt/android-sdk
./gradlew --no-daemon :app:testDebugUnitTest      # 테스트 582개
./gradlew --no-daemon :app:assembleRelease        # 서명 속성이 있을 때만 서명됨
```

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

## 9. 다음 요청: 윈도우 11용

"이 어플을 윈도우 11 용으로 만들어줘."라는 요청을 받았습니다. 소유자가 곧바로 멈추고
인수인계 정리를 요청해서 **설계도 코드도 시작하지 않았습니다.**

시작할 때 알아 둘 것:

- 만들기 전에 범위부터 물어야 합니다. 아직 정해지지 않은 것: 사진만 다룰지 다른 파일도
  다룰지, 폴더를 어떻게 고를지, 설치 파일의 모양, 안드로이드 앱의 기능 중 어디까지 넣을지.
- 4장에서 "아니오"인 폴더(이름 규칙, AI 요청, 오류 처리, 제안 흐름, 규칙 학습)는 JVM에서
  그대로 돕니다. 갤러리·넘겨받기·키 암호화·기록·화면은 윈도우에 맞게 새로 만들어야 합니다.
- 이 클라우드 환경은 Linux라서 **윈도우 프로그램을 직접 실행해 볼 수 없습니다.**
  어디까지 확인할 수 있는지를 설계 때 먼저 밝혀야 합니다.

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
(2026-12-15 기준 582 / 0 / 0 / 0).

릴리스 APK를 내보내기 전에 본 것: 서명 검증(`apksigner verify`), v1.0.0과 같은 인증서인지,
버전(코드 2, 1.1.0), 권한 목록, 공유 받기 설정, 키·설정 파일이 APK에 섞여 들어가지 않았는지.
