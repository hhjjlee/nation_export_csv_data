# 자막 만들기 — Windows 11 데스크톱판 설계

## 왜
휴대폰 앱(subtitle-app)으로 하던 일을 PC에서도 하고 싶다. PC는 큰 동영상 파일이 있는 곳이고, 화면이 넓어 편집·싱크 맞추기가 편하며, 동영상 처리가 빠르다.

## 목표 (첫 버전)
- 동영상 여러 개를 등록(파일 고르기·끌어다 놓기) → 하나씩 차례로 처리: 소리 꺼내기 → 받아쓰기(Gemini·Groq) → 번역(Gemini·Claude) → SRT 저장.
- 자막 편집(원문·한국어 고치기, 줄 삭제), 싱크 맞추기(전체 밀기, 한 줄 기준 맞추기, 자동 맞추기, 되돌리기), 미리보기 재생.
- 자막 입힌 MP4 만들기(한 개·여러 개 한꺼번에, 완성되면 자동으로도).
- 설치 없이 압축만 푸는 zip. `SubtitleMaker.exe` 두 번 누르면 실행.

## 하지 않는 것
- PC 안 받아쓰기(whisper): 다음 버전 (사용자 결정).
- 설치 프로그램(MSI), 자동 업데이트, macOS·Linux 배포판.

## 실패로 보는 것
- 휴대폰 앱이 망가지거나 동작이 바뀜.
- API 키가 평문으로 디스크에 남음. 키·서명 정보가 공개 저장소에 올라감.

## 접근법 (검토한 것)
1. **Kotlin + Compose Desktop, 핵심 코드 공유, ffmpeg·Java 동봉 zip (선택)**: 휴대폰과 같은 코드로 받아쓰기·번역·싱크가 똑같이 동작하고, 고치면 양쪽이 같이 고쳐진다. 크기가 크다(약 120MB).
2. 설치 프로그램(MSI, jpackage): Windows 빌드 서버가 필요하고 이 작업 환경에서 막힐 수 있다.
3. 다른 언어(C#/Electron)로 새로 작성: 코드를 두 벌 유지해야 한다.

## 결정 사항
- 공통 모듈 `subtitle-app/core`(Kotlin JVM 라이브러리): Android 의존이 없는 패키지(모델·SRT·싱크·받아쓰기·번역·Gemini·네트워크·파이프라인 실행기·순수 오디오/영상 분석)를 패키지 이름 그대로 옮긴다. Android 앱과 데스크톱이 함께 쓴다.
- 데스크톱 모듈 `subtitle-app/desktop`(Compose Multiplatform Desktop).
- 소리 꺼내기: ffmpeg로 16kHz mono PCM(s16le). AVI·MKV 등 형식 문제를 ffmpeg가 처리한다.
- 자막 입히기: 동봉 ffmpeg에 libass가 없다 → 자막을 Java2D로 투명 PNG(영상 폭 × 아래쪽 띠)로 그리고, concat 목록(그림별 표시 시간)으로 overlay. 인코딩은 libx264(veryfast, CRF 20), 소리는 AAC. 글꼴은 맑은 고딕(없으면 기본 산세리프), 흰 글자 + 반투명 검은 배경, 휴대폰과 같은 크기 규칙(짧은 변 × 0.055).
- 저장: `%APPDATA%\SubtitleMaker`(Windows), 그 밖은 `~/.subtitlemaker`. 작업·자막은 JSON 파일. API 키는 Windows DPAPI(JNA Crypt32)로 잠그고, Windows가 아니면 로컬 키 파일 AES-GCM.
- 원본 동영상은 복사하지 않고 그 자리에서 읽는다. SRT·자막 영상은 원본과 같은 폴더(쓸 수 없으면 문서 폴더)에 `이름.ko.srt` / `이름.sub.mp4`.
- 미리보기: ffmpeg로 꺼낸 작은 화면(초당 10장) + javax.sound 소리, 자막 겹쳐 보이기.
- 배포 zip: `SubtitleMaker.exe`(zig로 만든 작은 실행기) + `runtime`(jdk4py의 Java 25, Windows용) + `ffmpeg`(bytedeco ffmpeg 7.1.1 GPL Windows 빌드) + `app`(jar들) + 문제 확인용 `디버그 실행.bat`.
- ffmpeg가 GPL이므로 zip에 라이선스 안내를 넣는다(소스는 이 공개 저장소).

## 검증
- 이 작업 환경에는 Windows가 없다. 같은 프로그램을 Linux에서 실제 ffmpeg로 돌려 소리 꺼내기·자막 영상 만들기를 끝까지 확인하고, 화면은 화면 캡처 테스트로 확인한다. Windows 전용 부분(exe 실행기, DPAPI, 경로)은 사용자의 첫 실행에서 확인한다.
