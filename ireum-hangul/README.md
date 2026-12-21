# 이름한글 앨범 (ireum-hangul)

사진·동영상·문서 이름을 한글로 바꿔 주는 안드로이드 앱(`com.ireum.renamer.album`, v1.5.0 기반)입니다.
Google ML Kit 번역·언어 감지와, 선택하면 쓰는 기기 안의 Hy-MT 모델로 번역합니다.

## 출처
사용자가 제공한 소스 압축 파일을 그대로 가져온 뒤(커밋 "이름한글 앨범(v1.5.0) 소스를 받아 둠") 고쳤습니다.
압축 파일에 들어 있던 `gradle-wrapper.jar`는 같은 저장소의 `photo-renamer/gradle/wrapper/gradle-wrapper.jar`로 바꿨습니다
(`gradle-wrapper.properties`에 고정된 SHA-256 검증은 그대로입니다).

## 이번에 바뀐 것
| 영역 | 변경 | 파일 |
|---|---|---|
| 버그 | 확장자 없는 이름("Dr. Kim notes")의 마지막 단어를 확장자로 잘못 보던 문제 | `FilenameRules.extension` |
| 버그 | `DSC00123`, `IMG1234`, `IMG-20240101-WA0001`, `IMG_E1234`, `WhatsApp Image … at …`가 번역기에 쓰레기로 들어가던 문제 | `FilenameRules` (Parts) |
| 사전 | `switch` 하드코딩 → 데이터 표(영어 약 250개, 다국어 약 90개). 대소문자·공백·붙임표 무시, `iPhone`·`YouTube`·`KakaoTalk` 같은 상표가 대문자에서 잘리지 않음 | `TitleDictionary` |
| 품질 | 전각 괄호·쉼표·마침표(`（），。`) 정리, `캡쳐`→`캡처` | `KoreanTitle.refine` |
| 기억 | 수정한 이름을 제목 단위로 기억(번호·날짜가 달라도 적용), "내 사전" 직접 추가, 모든 언어 항목 | `TitleMemory`, `TitlePreferences` |

기존 사전 항목(`ana de armas` 포함)과 기존에 저장된 "수정한 번역 기억" 형식은 그대로 유지됩니다.

## 빌드·시험
```
export ANDROID_HOME=/opt/android-sdk
./gradlew :app:testDebugUnitTest   # 순수 자바 단위 시험 39개
./gradlew :app:assembleDebug
```
단위 시험은 순수 자바 클래스(`FilenameRules`, `KoreanTitle`, `TitleDictionary`, `TitleMemory`)만 다룹니다.
화면(대화상자)과 번역 엔진은 컴파일만 확인했고 실제 기기에서는 아직 실행해 보지 않았습니다.

## 아직 없는 것
- 내용(사진·문서)을 보고 이름 짓기: 기기 안의 Hy-MT는 번역 전용이라, 이미지·문서 이해에는 별도 AI 서비스(키·전송·비용)가 필요합니다.
- 이름 바꾼 기록과 되돌리기.
