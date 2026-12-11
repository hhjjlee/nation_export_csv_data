# Pretendard 3종 — 갤럭시 S25 시스템 글꼴용

갤럭시 S25(One UI)에 **폰 전체 글꼴**로 적용할 수 있게 준비한 Pretendard 글꼴입니다.

![Pretendard 3종을 폰 화면에 그린 미리보기](preview.png)

## 받기 (폰 브라우저에서 바로 눌러도 됩니다)

| 파일 | 내용 | 크기 | 바로 받기 |
|---|---|---|---|
| `Pretendard-Regular.ttf` | 기본 굵기(400) 한 가지. 가장 가볍고 무난합니다 | 2.6 MB | [받기](https://github.com/hhjjlee/nation_export_csv_data/raw/claude/charming-rubin-c3azc0/fonts/pretendard-galaxy-s25/Pretendard-Regular.ttf) |
| `PretendardVariable.ttf` | 가변 글꼴. 굵기 45~930을 파일 하나에 담았고 기본은 400입니다 | 6.4 MB | [받기](https://github.com/hhjjlee/nation_export_csv_data/raw/claude/charming-rubin-c3azc0/fonts/pretendard-galaxy-s25/PretendardVariable.ttf) |
| `PretendardGOVVariable.ttf` | 공공 서비스용 GOV 가변 글꼴. 한자 7,490자를 더 담았습니다 | 12.8 MB | [받기](https://github.com/hhjjlee/nation_export_csv_data/raw/claude/charming-rubin-c3azc0/fonts/pretendard-galaxy-s25/PretendardGOVVariable.ttf) |
| `bold/Pretendard-Bold.ttf` | (선택) 굵은 글씨용. Regular나 Variable과 짝으로 씁니다 | 2.5 MB | [받기](https://github.com/hhjjlee/nation_export_csv_data/raw/claude/charming-rubin-c3azc0/fonts/pretendard-galaxy-s25/bold/Pretendard-Bold.ttf) |
| `bold/PretendardGOV-Bold.ttf` | (선택) 굵은 글씨용. GOV Variable과 짝으로 씁니다 | 5.2 MB | [받기](https://github.com/hhjjlee/nation_export_csv_data/raw/claude/charming-rubin-c3azc0/fonts/pretendard-galaxy-s25/bold/PretendardGOV-Bold.ttf) |

### 어떤 파일을 고를까요

- **무난하게 쓰려면** `Pretendard-Regular.ttf`를 고르고, 설치 앱이 굵은 글씨 파일을 따로 받으면 `bold/Pretendard-Bold.ttf`도 붙이세요.
- **굵기 변화까지 담고 싶으면** `PretendardVariable.ttf`를 고르세요. 폰에서는 기본 굵기 400으로 보입니다. 앱이 요청하는 중간 굵기(500, 600 등)까지 실제로 바뀌는지는 One UI가 처리하기 나름이라 미리 장담할 수 없습니다. 굵은 글씨를 확실히 하려면 이 경우에도 `bold/Pretendard-Bold.ttf`를 붙이세요.
- **한자를 자주 보거나, I·l·1이 또렷이 구분되고 숫자 폭이 고정된 글꼴을 원하면** `PretendardGOVVariable.ttf`를 고르세요. 짝 파일은 `bold/PretendardGOV-Bold.ttf`입니다. 세 파일 중 가장 커서, 설치 앱에서 실패하면 다른 두 파일을 쓰세요.

삼성의 글꼴 교체 구조는 **보통**과 **굵게** 두 칸만 있습니다. 가변 글꼴을 보통 칸에 넣으면 기본 굵기(400)로 보이고, 굵게 칸을 비워 두면 시스템이 보통 글자를 인위적으로 두껍게 그릴 수 있습니다.

## 무엇을 했나요

1. Pretendard 공식 저장소의 최신 배포판(v1.3.9)에서 **TrueType 판**만 골랐습니다. 삼성의 글꼴 교체 방식(FlipFont)은 전통적으로 TTF를 기준으로 동작하고, 설치 앱 안내서도 TTF를 기준으로 설명하기 때문입니다.
2. 갤럭시 시스템 글꼴로 쓸 때 문제가 되는 항목을 하나씩 검사했고, **5개 파일 모두 12개 항목을 통과**했습니다. 그래서 글꼴은 **한 바이트도 고치지 않았습니다**. 원본과 같은지는 아래 SHA-256으로 확인할 수 있습니다.
3. 고치지 않은 이유가 하나 더 있습니다. Pretendard 라이선스(OFL)는 **'Pretendard'를 예약 이름**으로 정해 두어서, 글꼴을 고치면 이름을 바꿔야 합니다. 원본 그대로여야 설정 화면에 'Pretendard'로 나옵니다.

| 검사 항목 | 기준 | Regular | Variable | GOV Variable |
|---|---|---|---|---|
| 윤곽선 형식 | TrueType(glyf) | ✔ | ✔ | ✔ |
| 파일 손상 | 모든 표 해석·체크섬 정상 | ✔ | ✔ | ✔ |
| 설치 제한(fsType) | 0 = 제한 없음 | ✔ 0 | ✔ 0 | ✔ 0 |
| 문자표(cmap) | Windows 유니코드(3,1,4) | ✔ | ✔ | ✔ |
| 한글 음절 | 11,172자 전부 | ✔ | ✔ | ✔ |
| 한글 자모(ㄱ~ㅣ) | 51자 | ✔ | ✔ | ✔ |
| 영문·숫자·기호 | 95자 | ✔ | ✔ | ✔ |
| 글리프 수 | 65,535개 미만 | ✔ 14,716 | ✔ 14,757 | ✔ 23,410 |
| 가변 기본 굵기 | 400(Regular) | 고정 400 | ✔ 400 | ✔ 400 |
| 줄 높이 | 삼성 기본 1.172 em과 ±5% 이내 | ✔ 1.193 (+1.8%) | ✔ 1.193 (+1.8%) | ✔ 1.193 (+1.8%) |
| 글자 위아래 경계 | 삼성 기본 1.056 / −0.271 em과 비슷 | ✔ 1.061 / −0.294 | ✔ 1.061 / −0.294 | ✔ 1.061 / −0.324 |
| 글꼴 이름 | 영문 이름 있음 | Pretendard | Pretendard Variable | Pretendard GOV Variable |

삼성 기본 글꼴 값은 Roboto(1900/−500, 2048 단위)와 같고, One UI 시스템 글꼴을 분석한 [공개 자료](https://github.com/lyfiiu/SourceHanSerif-S26U)의 값(928/−244, 1000 단위)과도 일치합니다. 이 자료는 다른 글꼴(본명조)을 갤럭시에 맞추느라 줄 높이와 가변 기본 굵기를 고쳐야 했는데, Pretendard는 두 가지 모두 처음부터 맞아서 고칠 필요가 없었습니다.

### Pretendard GOV는 무엇이 다른가요

일반판과 글자 하나하나를 비교하면 876자의 모양이나 폭이 다르고, 7,907자가 더 있습니다.

- 대문자 **I**, 소문자 **l**, 숫자 **1**의 모양을 또렷이 구분합니다.
- **숫자 폭이 모두 같아서** 시계나 표에서 숫자 자리가 흔들리지 않습니다.
- 괄호와 콜론 같은 **문장부호를 한글 가운데 높이**에 맞춥니다.
- **한자 7,490자**(통합 한자 7,138자, 호환 한자 352자)와 세로쓰기 정보를 더했습니다. 일반판에는 한자가 없어서, 한자가 나오면 폰 기본 글꼴로 대신 보입니다.

## 폰에 적용하기

> **먼저 알아 둘 점.** 삼성은 2026년 3월 보안 패치부터 One UI 8.0(3월 패치 이후)과 One UI 8.5에서 루팅 없이 외부 글꼴을 넣는 길을 막았습니다. 그 뒤로 나온 우회 방법이 아래 두 가지인데, **보도와 앱 설명서를 바탕으로 정리했고 실제 기기에서 직접 확인하지는 못했습니다.** 삼성 업데이트로 다시 막힐 수 있습니다.

```mermaid
flowchart TD
    A["설정 → 휴대전화 정보 → 소프트웨어 정보<br/>One UI 버전과 보안 패치 수준 확인"] --> B{"One UI 8.0 이상이고<br/>2026년 3월 이후 패치?"}
    B -- 아니오 --> C["zFont 3 최신판<br/>Local 탭에서 TTF 불러와 적용"]
    B -- 예 --> D["방법 1: SamFonts + Shizuku"]
    B -- 예 --> E["방법 2: zFont 3.9.2.3 이상<br/>(실험판, 기기 관리자 방식)"]
    C --> F["설정 → 디스플레이 → 글꼴 크기 및 스타일<br/>→ 글꼴 스타일에서 Pretendard 선택"]
    D --> F
    E --> F
```

### 1단계 — 파일을 폰으로 옮기기

위 표의 **받기** 링크를 폰 브라우저에서 누르면 `내 파일 → 다운로드` 폴더에 저장됩니다. 이 대화에서 보내 드린 파일을 저장해도 됩니다.

### 2단계 — 설치 앱으로 글꼴 패키지 만들기

**방법 1: SamFonts** (오픈소스, 무료 · [GitHub](https://github.com/fahadalijaved/SamFonts))

1. 설명서 기준 요구 사항은 One UI 8.0 이상, Android 14 이상, 그리고 **Shizuku 실행**입니다. 설명서에 "UID 1000 권한으로 실행된 Shizuku"라고 적혀 있어서, 일반적인 무선 디버깅으로 켠 Shizuku로 충분한지는 확인하지 못했습니다.
2. SamFonts 배포 페이지에서 앱을 받아 설치하고 Shizuku 권한을 허용합니다.
3. 받은 TTF를 고르거나 `/sdcard/SamFonts/` 폴더에 넣습니다. 이 폴더에 넣으면 앱을 열 때 자동으로 찾습니다.
4. 굵은 글씨 파일을 따로 붙이는 기능이 있으니 `bold/` 폴더의 짝 파일을 붙입니다.
5. 설정에 보일 이름을 정하고 설치합니다.

**방법 2: zFont 3 (3.9.2.3 이상)**

1. 2026년 9월 보도에 따르면 이 판은 **기기 관리자(Device Admin) 권한**을 써서 One UI 8과 9에서 루팅 없이 다시 글꼴을 적용합니다. Play 스토어판이 아닌 **실험판**이라 개발자 공식 채널에서 받아야 하고, 기종과 펌웨어에 따라 결과가 다를 수 있습니다.
2. 앱에서 **Local** 탭 → **+** 버튼 → 받은 TTF 선택 → **Apply** → **Auto (Recommended)** → **Build** 순서로 진행하고 앱 안내를 따릅니다.
3. 일부 안내서는 중간에 Samsung Cloud에 설정만 백업했다가 복원하는 단계를 요구합니다.

### 3단계 — 글꼴 고르기

**설정 → 디스플레이 → 글꼴 크기 및 스타일 → 글꼴 스타일**에서 Pretendard를 고릅니다. 일부 앱은 바로 바뀌지 않아 재시작이 필요할 수 있습니다.

### 되돌리기와 주의할 점

- 원래대로 돌리려면 같은 메뉴에서 **기본** 글꼴을 고르고, 설치 앱이 만든 글꼴 패키지를 지웁니다.
- Shizuku와 기기 관리자는 **강한 권한**입니다. 앱은 공식 배포처에서만 받고, 다 쓴 뒤에는 권한을 거둬도 글꼴이 유지되는지 확인해 보세요.
- **루팅은 권하지 않습니다.** Knox 보안이 영구히 꺼져 삼성 월렛, 보안 폴더 같은 기능을 못 쓰게 되고 보증에도 영향이 있습니다.
- 폰 전체 적용이 안 되더라도 글꼴 파일을 직접 고를 수 있는 앱(전자책, 동영상 플레이어 자막, 문서 편집 앱 등)에서는 이 TTF를 그대로 쓸 수 있습니다.

## 파일 확인 (SHA-256)

```
6d0af5258997aec7354a6e340fc2325ba321c410ca48b3af858c8c3d6e92a324  Pretendard-Regular.ttf
3090ccde0442bb347aa7685d9ba8b17436a60682df6e8f92a9a670de14056e22  PretendardVariable.ttf
4fd4391c698344496a13dadb3792e3b4cba592425f387e41ce59d68f904ae854  PretendardGOVVariable.ttf
c16b88c670d23e83fa1170c954cbc4822d3b8dad3c3cde15d798a94b43d97985  bold/Pretendard-Bold.ttf
4a72e78753b42a16308597b597f050ecd1d4baad92cbae8cdf4bcf0d28828da7  bold/PretendardGOV-Bold.ttf
```

이 값은 [Pretendard 공식 저장소](https://github.com/orioncactus/pretendard) v1.3.9 배포 파일과 바이트 단위로 같습니다. 이 폴더에서 `sha256sum -c SHA256SUMS.txt`로 확인할 수 있습니다.

## 다시 검사하거나 미리보기를 다시 만들려면

```bash
pip install fonttools
python3 tools/galaxy_font_check.py *.ttf bold/*.ttf   # 갤럭시 기준 검사

# 미리보기 이미지 (Node.js와 Playwright 필요)
node tools/render_preview.js "$PWD/tools/preview.html" "$PWD/preview.png" 2
```

## 라이선스

Pretendard © Kil Hyung-jin, [SIL Open Font License 1.1](OFL-LICENSE.txt). 개인·상업용으로 자유롭게 쓰고 나눌 수 있지만, 글꼴 파일만 따로 파는 것은 안 되고, 고친 판은 'Pretendard' 이름을 쓸 수 없습니다.

## 참고 자료

- Pretendard 공식 저장소 — <https://github.com/orioncactus/pretendard>
- SamFonts 저장소 — <https://github.com/fahadalijaved/SamFonts>
- 삼성의 외부 글꼴 차단 (2026년 3월) — [SamMobile](https://www.sammobile.com/news/samsung-closes-loophole-that-allowed-unauthorized-third-party-apps-add-fonts-to-one-ui/), [9to5Google](https://9to5google.com/2026/03/31/samsung-quietly-removed-third-party-font-support-one-ui-8-5/), [Notebookcheck](https://www.notebookcheck.net/One-UI-March-2026-update-breaks-custom-fonts-on-Galaxy-phones.1262970.0.html), [AndroidSage](https://www.androidsage.com/2026/04/02/you-can-no-longer-install-custom-fonts-on-samsung)
- 우회 방법 — [Sammy Fans: zFont 3.9.2.3](https://www.sammyfans.com/2026/09/11/zfont-restores-custom-font-support-on-one-ui-8-and-9/), [AndroidSage: One UI 8.0·8.5](https://www.androidsage.com/2026/04/28/custom-fonts-install-on-samsung-one-ui-8-0-8-5/), [AndroidSage: One UI 9](https://www.androidsage.com/2026/09/22/how-to-install-custom-fonts-on-samsung-one-ui-9/)
- 갤럭시 시스템 글꼴 치수 분석 — <https://github.com/lyfiiu/SourceHanSerif-S26U>
