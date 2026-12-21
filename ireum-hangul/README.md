# 이름한글 앨범 (ireum-hangul)

사진·동영상·문서 이름을 한글로 바꿔 주는 안드로이드 앱(`com.ireum.renamer.album`)입니다.
Google ML Kit 번역·언어 감지와, 선택하면 쓰는 기기 안의 Hy-MT 모델로 번역합니다.
v1.6.0부터는 본인의 Gemini API 키로, v1.7.0부터는 Claude API 키로도 사진 내용을 보고 이름을 지을 수 있습니다.

## 출처
사용자가 제공한 v1.5.0 소스 압축 파일을 그대로 가져온 뒤(커밋 "이름한글 앨범(v1.5.0) 소스를 받아 둠") 고쳤습니다.
압축 파일에 들어 있던 `gradle-wrapper.jar`는 같은 저장소의 `photo-renamer/gradle/wrapper/gradle-wrapper.jar`로 바꿨습니다
(`gradle-wrapper.properties`에 고정된 SHA-256 검증은 그대로입니다).

## v1.9.0에서 바뀐 것
| 영역 | 변경 | 파일 |
|---|---|---|
| AI | 설정 → 내용으로 이름 짓기 → Gemini 모델 / Claude 모델. 입력한 키로 Google(`v1beta/models`, generateContent 지원 모델만)·Anthropic(`v1/models`)의 모델 목록을 받아 고르고, 목록에 없는 이름은 직접 입력. 받지 못하면 기본 모델과 직접 입력만 보임 | `AiModels`, `SettingsDialog.models` |
| AI | Claude는 모델에 따라 요청을 바꿈: `fallbacks`는 Fable 5.1·5.2, Opus 5·5.5, Sonnet 5.5에만, `effort`는 4.6 이후 세대에만 보냄. 모델이 받지 않는 옵션으로 400이 나면 남은 사진을 보내지 않고 "다른 모델을 고르세요"로 안내 | `ClaudeTitles` |
| 화면 | 작업 중 "이름 짓기: Claude (claude-opus-5-5)", "번역: Google 번역" 표시 | `MainActivity.render` |

## v1.8.0에서 바뀐 것
| 영역 | 변경 | 파일 |
|---|---|---|
| 연동 | 공유 창에 "바로 이름 짓기"(별도 항목). 받은 파일을 목록에 올린 뒤 이어서 이름을 지음: 사진은 고른 AI(그 서비스로 보내는 데 한 번 동의한 경우만), 나머지와 AI가 못 지은 것은 번역. 적용은 미리보기 확인 후 | `AutoNaming`, `RenameSession.select(…, autoName)`, `AndroidManifest.xml`(activity-alias) |
| 연동 | 폴더 자동 정리: 설정에서 지켜볼 사진 폴더를 고르면, 새 사진이 생길 때 "새 사진 N장" 알림. 누르면 그 사진들로 바로 이름 짓기. 사진 보관함이 바뀔 때 깨어나는 작업(JobScheduler)이라 앱을 열어 두지 않아도 되고, 휴대폰을 다시 켜도 이어짐. 한 번에 최대 200장 | `FolderWatch`, `FolderWatchJob`, `FolderWatchBoot` |

## v1.7.0에서 바뀐 것
| 영역 | 변경 | 파일 |
|---|---|---|
| 화면 | 다크모드. 설정 → 화면 테마(시스템 설정 따르기 / 밝게 / 어둡게). 대화상자와 상태 표시줄도 따라 바뀜. 글자색 대비를 두 모드 모두 시험으로 확인(본문 7:1, 보조 글자 4.5:1 이상) | `Palette`, `res/values/styles.xml` |
| 화면 | 목록 모양 4가지 추가: 그리드형(2열), 작은 그리드형(3열), 사진 크게 보기형, 이름만 한 줄형. 사진은 작은 그림으로 보이고, 칸을 누르면 작업 메뉴가 뜸 | `ListStyle`, `WorkAdapter`, `RowThumbnails` |
| 새 기능 | 내용으로 이름 짓기에서 Claude 선택. 설정 → 내용으로 이름 짓기 → 사용할 AI. 키·동의·사용량은 서비스마다 따로 | `ClaudeTitles`, `AiProvider` |

## v1.6.0에서 바뀐 것
| 영역 | 변경 | 파일 |
|---|---|---|
| 버그 | 확장자 없는 이름("Dr. Kim notes")의 마지막 단어를 확장자로 잘못 보던 문제 | `FilenameRules.extension` |
| 버그 | `DSC00123`, `IMG1234`, `IMG-20240101-WA0001`, `IMG_E1234`, `WhatsApp Image … at …`가 번역기에 그대로 들어가던 문제 | `FilenameRules` (Parts) |
| 사전 | `switch` 하드코딩 → 데이터 표 3개, 모두 304개(기기·앱 이름 108, 영어 123, 다국어 73). 대소문자·공백·붙임표를 가리지 않고, `iPhone`·`YouTube`·`KakaoTalk`이 대문자에서 잘리지 않음. 기기·앱 이름은 원본 언어를 무엇으로 골라도 적용 | `TitleDictionary` |
| 품질 | 전각 괄호·쉼표·마침표(`（），。`) 정리, `캡쳐`→`캡처` | `KoreanTitle.refine` |
| 기억 | 수정한 이름을 제목 단위로 기억(번호·날짜가 달라도 적용), "내 사전" 직접 추가, 모든 언어 항목. 카메라·화면 캡처처럼 기기가 붙인 이름은 그 파일에만 기억 | `TitleMemory`, `TitlePreferences` |
| 새 기능 | 내용으로 이름 짓기: 사진을 긴 변 1280px 이하로 줄여 Gemini로 보내 한국어 제목을 받음 | `GeminiTitles`, `PhotoSample`, `RenameSession.nameByContent` |
| 새 기능 | 이름 바꾼 기록과 되돌리기: 한 번에 바꾼 파일을 묶음으로 기록(최근 2,000개), 고른 파일의 옛 이름을 미리보기에 올려 확인 후 적용 | `RenameHistory`, `HistoryDialog`, `RenameSession.undo` |

기존 사전 항목(`ana de armas` 포함)과 이미 저장된 "수정한 번역 기억"은 그대로 쓰입니다.

## 내용으로 이름 짓기를 쓸 때 알아 둘 점
- 설정 → "내용으로 이름 짓기"에서 본인의 Gemini API 키를 넣습니다. 키는 앱 전용 저장소에만 두고(암호화하지는 않음), 백업·기기 옮기기 대상에서 뺐습니다. 요청 헤더로만 보내며 화면·오류 글에 싣지 않습니다.
- 키의 모양(`AIza…`, `AQ.…` 등)은 가리지 않습니다. 공백 없이 20자 이상이면 받고, 틀린 키인지는 Google의 응답으로 알려 줍니다.
- 보낼 때마다 몇 장을 Google로 보내는지 확인 창이 뜹니다. 원본 사진은 바뀌지 않고, 지은 이름은 미리보기에서 확인한 뒤 적용합니다.
- 직접 넣은 이름과 AI가 이미 지은 이름은 보내지 않습니다. 숫자뿐인 이름(`20240101_123456`)은 지은 제목 뒤에 그대로 붙여 이름이 겹치지 않게 합니다.
- 사용 한도(429)에 걸리면 35초 기다렸다가 한 번 더 시도하고, 그래도 안 되면 멈춥니다. 다시 누르면 남은 사진만 보냅니다.
- 모델 이름은 `gemini-flash-latest`로 고정입니다(`GeminiTitles.MODEL`).
- Claude는 Messages API(`anthropic-version: 2026-10-21`)로 `claude-opus-5-5`를 부릅니다. 짧은 제목 하나라 `effort: low`, 답은 JSON 스키마로 받고, 안전 분류기가 거절하면 서버가 다른 모델로 다시 돌리도록(`fallbacks: "default"`) 했습니다. 그래도 거절되면 그 사진만 "직접 입력"으로 남깁니다.
- 안드로이드 6(API 23)까지 지원해야 해서 공식 Java SDK 대신 `HttpURLConnection`으로 직접 부릅니다. 크레딧 부족(400 "credit balance")과 키 오류(401·403)는 남은 사진을 보내지 않고 멈춥니다.
- Claude 키는 Claude Console(platform.claude.com) → API Keys에서 만듭니다. 요금은 그 계정에 청구됩니다.

## 빌드·시험
```
export ANDROID_HOME=/opt/android-sdk
./gradlew :app:testDebugUnitTest   # 단위 시험 126개
./gradlew :app:assembleDebug
```
단위 시험은 안드로이드 없이 도는 부분(`FilenameRules`, `KoreanTitle`, `TitleDictionary`, `TitleMemory`,
`GeminiTitles`·`ClaudeTitles`의 요청·응답·오류 해석, `Palette`의 모드 선택과 글자 대비, `ListStyle`의 칸 나누기, `RenameHistory`, `PhotoSample`의 크기 계산, 어떤 사진을 AI로 보낼지)을 다룹니다.
API 수준 문제는 `./gradlew :app:lintDebug`로 확인합니다(NewApi 0건).

## 확인하지 못한 것
- 실제 기기·에뮬레이터 실행: 화면(대화상자), 미디어 이름 변경, 되돌리기 흐름은 컴파일과 코드 검토로만 확인했습니다.
- 다크모드·새 목록 모양의 실제 화면: 에뮬레이터가 없어 보지 못했습니다.
- 공유 창의 "바로 이름 짓기"와 폴더 자동 정리 알림: 실제 기기에서 확인하지 못했습니다. 제조사 절전 설정에 따라 알림이 늦게 올 수 있습니다.
- 실제 Claude 호출: 잘못된 키로 보내 401이 오는 것만 확인했고, 사진을 보내 제목을 받는 것은 확인하지 못했습니다.
- 실제 Gemini 호출: 키가 없어 요청·응답 형식은 문서 기준으로 만들고 단위 시험으로만 확인했습니다.
- 파일 선택기로 고른 파일(갤러리·앨범 사진이 아닌 것)의 되돌리기는 앱이 그 파일에 접근할 권한을 아직 가지고 있을 때만 됩니다.
