# 만든 실행 파일(PhotoRenamer.exe)이 이 윈도우에서 제대로 도는지 확인한다.
#   -App      PhotoRenamer.exe가 든 폴더
#   -Out      결과(report.txt, self-check.png)를 둘 폴더
#   -Place    프로그램을 다른 이름의 폴더로 복사해, 거기서 실행해 본다
#             latin  = 영문 윈도우의 글자표에 들어 있는 비영문 글자(한국어 윈도우에서 한글 폴더에 둔 것과 같은 경우)
#             hangul = 한글(영문 윈도우의 글자표에는 없는 글자)
param(
    [Parameter(Mandatory)][string]$App,
    [string]$Out = 'self-check-out',
    [ValidateSet('', 'latin', 'hangul')][string]$Place = ''
)
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.Encoding]::UTF8

New-Item -ItemType Directory -Force $Out | Out-Null
$outDir = (Resolve-Path $Out).Path
$appDir = (Resolve-Path $App).Path
$places = @{ latin = 'Fotos été (año)'; hangul = '새 폴더 (사진 이름 정리)' }
if ($Place) {
    $copy = Join-Path $outDir $places[$Place]
    Copy-Item -Recurse -Force $appDir $copy
    $appDir = $copy
}
$exe = Join-Path $appDir 'PhotoRenamer.exe'

# 한글과 그림 글자가 든 이름의 파일을 인자로 넘겨, 탐색기 "보내기"로 받는 경로가 온전히 전달되는지 본다.
$photoDir = Join-Path $outDir '여행 사진'
New-Item -ItemType Directory -Force $photoDir | Out-Null
$photo = Join-Path $photoDir '바다 🌊 첫날.jpg'
[IO.File]::WriteAllBytes($photo, [byte[]](0xFF, 0xD8, 0xFF, 0xD9))

$report = Join-Path $outDir 'report.txt'
Remove-Item -Force -ErrorAction SilentlyContinue $report
"실행: $exe"
"시스템 코드 페이지: $([Text.Encoding]::GetEncoding(0).CodePage)"
$p = Start-Process -FilePath $exe -ArgumentList @("--self-check=`"$report`"", "`"$photo`"") -Wait -PassThru
"종료 코드: $($p.ExitCode)"
if (Test-Path $report) { Get-Content -Encoding utf8 $report } else { '결과 파일이 만들어지지 않았습니다.' }
if ($p.ExitCode -ne 0) { exit 1 }
if (-not (Select-String -Path $report -Pattern '^RESULT: OK$' -Quiet)) { exit 1 }
# 넘긴 사진의 경로가 깨지지 않고 도착해, 그 파일을 실제로 찾았어야 한다(건너뛴 것은 통과가 아니다).
if (-not (Select-String -Path $report -Pattern '^OK 실행 인자로 받은 경로' -Quiet)) {
    '넘긴 사진의 경로가 프로그램에 도착하지 않았습니다.'
    exit 1
}
