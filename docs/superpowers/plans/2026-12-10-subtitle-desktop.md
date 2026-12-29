# 자막 만들기 데스크톱판 구현 계획

**Goal:** 설계 문서의 Windows 11 데스크톱판 첫 버전을 만든다.
**Spec:** `docs/superpowers/specs/2026-12-10-subtitle-desktop-design.md`
**Tech Stack:** Kotlin 2.5.0, Compose Multiplatform 1.11.0 (desktop), kotlinx-coroutines, kotlinx-serialization, OkHttp, anthropic-java, JNA(DPAPI), ffmpeg 7.1.1(bytedeco GPL Windows 빌드), jdk4py Java 25 런타임, zig(실행기).

## Global Constraints
- 휴대폰 앱 동작은 바뀌지 않는다: 옮긴 뒤에도 Android 단위 테스트 전부 통과, 서명 APK 빌드 통과.
- 패키지 이름은 그대로(`com.subtitlemaker.app.*`). 데스크톱 고유 코드는 `com.subtitlemaker.desktop.*`.
- 키·키스토어·비밀번호·바이너리(zip, jar, exe, apk)는 커밋하지 않는다.
- 화면 문구는 한국어, 휴대폰 앱과 같은 말투.

## Review Focus
1. 한글·공백·괄호가 든 Windows 경로(`C:\Users\홍길동\동영상\a b (1).mp4`): ffmpeg 인자와 concat 목록 따옴표 처리.
2. 소리 트랙이 없는 동영상 / ffmpeg가 못 여는 파일: 알 수 없는 오류가 아니라 NO_AUDIO·BROKEN_VIDEO로 알림.
3. 처리 중 프로그램 종료 후 다시 실행: 하던 작업이 대기 중으로 돌아가 이어서 처리.
4. 자막이 없는 구간·겹치는 자막·영상보다 긴 자막: 자막 영상이 끊기지 않고 끝까지 만들어짐.
5. ffmpeg 파일을 찾지 못함: 어디에 있어야 하는지 알려 줌.

## Tasks
- **W1 공통 모듈**: Android 의존 없는 파일·테스트를 `core/`로 `git mv`. `:app`은 `implementation(project(":core"))`. 확인: `:core:test`, `:app:testDebugUnitTest`, `:app:assembleRelease` 통과, 테스트 수 합계가 옮기기 전과 같음.
- **W2 데스크톱 엔진**: `AppDirs`, `JsonJobStore`(JobStore 구현, 파일 저장·Flow), `DesktopSettings`(설정 JSON + `SecretBox`: DPAPI/AES-GCM), `Ffmpeg`(위치 찾기·실행·진행률 파싱), `FfmpegAudio`(PCM 추출, 오류 분류), `DesktopPipelineEnv`, `JobRunner`(차례로 처리, 취소, 시작 시 끊긴 작업 복구). 테스트: 저장·복구, 키 암호화 왕복, 진행률 파싱, 실제 ffmpeg로 PCM 추출(무음·소리 없는 파일 포함).
- **W3 자막 영상**: `SubtitlePainter`(Java2D PNG), `OverlayPlan`(cue → concat 항목, 빈 구간 포함), `BurnIn`(ffmpeg 명령·진행률·취소). 테스트: 계획 계산, 경로 따옴표, 실제 ffmpeg로 짧은 영상 만들고 특정 시각의 프레임에 자막이 있는지 픽셀로 확인.
- **W4 화면**: 홈(목록·여러 개 선택·끌어다 놓기·일괄 SRT/자막 영상), 진행, 편집기(자막 줄·편집·싱크·미리보기 플레이어), 설정. 확인: ImageComposeScene 캡처로 화면을 보고, Linux에서 실제 실행해 흐름 확인(가짜 엔진).
- **W5 배포**: `desktop/packaging/build-windows-zip.sh`, 실행기 C 소스, README·RELEASE_NOTES, zip을 만들어 내용·크기 확인 후 전달.
