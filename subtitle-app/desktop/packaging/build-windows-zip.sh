#!/usr/bin/env bash
# 자막 만들기(Windows 11) 배포 zip을 만든다. Linux에서 실행한다.
#
#   desktop/packaging/build-windows-zip.sh [출력 폴더]
#
# 들어가는 것
#   SubtitleMaker.exe  실행기(launcher.c를 zig로 Windows용으로 빌드)
#   app\               프로그램 jar (gradle :desktop:windowsAppJars)
#   runtime\           Java 21 실행 환경(conda-forge의 Windows용 OpenJDK에서 jlink로 필요한 모듈만)
#   ffmpeg\            ffmpeg.exe·ffprobe.exe와 DLL(Maven Central bytedeco ffmpeg windows-x86_64-gpl)
#   licenses\          ffmpeg GPL 안내와 전문
#   debug-run.bat      콘솔 창에서 실행(오류 확인용), README.txt
#
# 받은 파일은 WORK(기본: desktop/build/windows-package)에 보관해 다시 받지 않는다.
# 다른 것을 쓰려면 JRE_DIR(만들어 둔 Windows용 Java 실행 환경), WIN_JMODS(Windows용 jmods 폴더),
# FFMPEG_DIR(ffmpeg.exe가 있는 폴더), ZIG(zig 실행 파일)를 지정한다. jlink는 PATH의 것(JLINK로 바꿀 수 있음).
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
PROJECT="$(cd "$HERE/../.." && pwd)"
WORK="${WORK:-$PROJECT/desktop/build/windows-package}"
OUT="${1:-$WORK/out}"
VERSION="$(sed -n 's/^version = "\(.*\)"/\1/p' "$PROJECT/desktop/build.gradle.kts")"
FFMPEG_VERSION="${FFMPEG_VERSION:-7.1.1-1.5.12}"
NAME="SubtitleMaker-$VERSION-windows-x64"
mkdir -p "$WORK" "$OUT"

echo "== 1/5 프로그램 jar"
(cd "$PROJECT" && "${GRADLE:-./gradlew}" -q :desktop:windowsAppJars)
APP_JARS="$PROJECT/desktop/build/app-windows"
ls "$APP_JARS"/skiko-awt-runtime-windows-x64-*.jar >/dev/null
if ls "$APP_JARS" | grep -q linux; then echo "Linux용 jar가 섞였어요" >&2; exit 1; fi

echo "== 2/5 Java 실행 환경 (jlink)"
# 이 PC의 jlink와 같은 버전의 Windows용 OpenJDK 모듈(jmods)을 conda-forge에서 받아 필요한 모듈만 묶는다.
# java.se 전체 + 한국어 코드 페이지(jdk.charsets) + Windows 인증서 저장소(jdk.crypto.mscapi) 등.
MODULES="java.se,jdk.unsupported,jdk.charsets,jdk.localedata,jdk.crypto.ec,jdk.crypto.mscapi,jdk.crypto.cryptoki,jdk.zipfs,jdk.accessibility,jdk.net,jdk.management,jdk.security.auth,jdk.naming.dns"
if [ -z "${JRE_DIR:-}" ]; then
    JLINK="${JLINK:-jlink}"
    JDK_VERSION="$("$JLINK" --version 2>/dev/null | grep -v '^Picked up' | tail -1)"
    if [ -z "${WIN_JMODS:-}" ]; then
        CONDA="$WORK/openjdk-win-$JDK_VERSION"
        if [ ! -d "$CONDA/pkg/Library/lib/jvm/jmods" ]; then
            rm -rf "$CONDA" && mkdir -p "$CONDA"
            curl -fsSL -o "$CONDA/repodata.json" https://conda.anaconda.org/conda-forge/win-64/current_repodata.json
            PKG="$(python3 - "$CONDA/repodata.json" "$JDK_VERSION" <<'PY'
import json, sys
d = json.load(open(sys.argv[1]))
c = [(v["build_number"], k) for k, v in d.get("packages.conda", {}).items() if v["name"] == "openjdk" and v["version"] == sys.argv[2]]
print(max(c)[1] if c else "")
PY
)"
            [ -n "$PKG" ] || { echo "conda-forge에 Windows용 OpenJDK $JDK_VERSION 이 없어요. WIN_JMODS로 jmods 폴더를 지정하세요." >&2; exit 1; }
            curl -fsSL -o "$CONDA/openjdk.conda" "https://conda.anaconda.org/conda-forge/win-64/$PKG"
            python3 -c "import zstandard" 2>/dev/null || python3 -m pip install --quiet --target "$WORK/py" zstandard
            (cd "$CONDA" && python3 -m zipfile -e openjdk.conda x && PYTHONPATH="$WORK/py" python3 - x/pkg-*.tar.zst <<'PY'
import sys, tarfile, zstandard
with open(sys.argv[1], "rb") as f, tarfile.open(fileobj=zstandard.ZstdDecompressor().stream_reader(f), mode="r|") as t:
    t.extractall("pkg", filter="data")
PY
            )
        fi
        WIN_JMODS="$CONDA/pkg/Library/lib/jvm/jmods"
    fi
    JRE_DIR="$WORK/runtime"
    rm -rf "$JRE_DIR"
    "$JLINK" --module-path "$WIN_JMODS" --add-modules "$MODULES" --strip-debug --no-header-files --no-man-pages \
        --output "$JRE_DIR"  # 압축은 zip에 맡긴다(jlink에서 압축하면 zip이 더 커진다)
fi
for f in bin/javaw.exe bin/java.exe lib/modules; do [ -f "$JRE_DIR/$f" ] || { echo "Java 실행 환경에 $f 없음: $JRE_DIR" >&2; exit 1; }; done
grep -q 'jdk.charsets' "$JRE_DIR/release"

echo "== 3/5 ffmpeg"
if [ -z "${FFMPEG_DIR:-}" ]; then
    JAR="$WORK/ffmpeg-$FFMPEG_VERSION-windows-x86_64-gpl.jar"
    if [ ! -f "$JAR" ]; then
        curl -fsSL -o "$JAR.part" "https://repo1.maven.org/maven2/org/bytedeco/ffmpeg/$FFMPEG_VERSION/ffmpeg-$FFMPEG_VERSION-windows-x86_64-gpl.jar"
        mv "$JAR.part" "$JAR"
    fi
    rm -rf "$WORK/ffmpeg-jar" && mkdir -p "$WORK/ffmpeg-jar"
    (cd "$WORK/ffmpeg-jar" && python3 -m zipfile -e "$JAR" .)
    FFMPEG_DIR="$WORK/ffmpeg-jar/org/bytedeco/ffmpeg/windows-x86_64-gpl"
fi
[ -f "$FFMPEG_DIR/ffmpeg.exe" ] && [ -f "$FFMPEG_DIR/ffprobe.exe" ]

echo "== 4/5 실행기"
if [ -z "${ZIG:-}" ]; then
    [ -x "$WORK/zig/ziglang/zig" ] || python3 -m pip install --quiet --target "$WORK/zig" ziglang
    ZIG="$WORK/zig/ziglang/zig"
fi
mkdir -p "$WORK/launcher"
(cd "$HERE" && "$ZIG" cc -target x86_64-windows-gnu -O2 -Wl,--subsystem,windows launcher.c launcher.rc -o "$WORK/launcher/SubtitleMaker.exe")

echo "== 5/5 묶기"
STAGE="$WORK/stage/$NAME"
rm -rf "$WORK/stage" && mkdir -p "$STAGE/app" "$STAGE/ffmpeg" "$STAGE/licenses"
cp "$WORK/launcher/SubtitleMaker.exe" "$STAGE/"
cp "$APP_JARS"/*.jar "$STAGE/app/"
cp -r "$JRE_DIR" "$STAGE/runtime"
cp "$FFMPEG_DIR/ffmpeg.exe" "$FFMPEG_DIR/ffprobe.exe" "$STAGE/ffmpeg/"
for f in "$FFMPEG_DIR"/*.dll; do case "$(basename "$f")" in jni*) ;; *) cp "$f" "$STAGE/ffmpeg/" ;; esac; done
cp "$HERE/ffmpeg-license.txt" "$STAGE/licenses/ffmpeg.txt"
cp /usr/share/common-licenses/GPL-3 "$STAGE/licenses/GPL-3.0.txt"
# Windows 메모장과 cmd가 바로 읽도록: README는 UTF-8 BOM + CRLF, bat은 ASCII + CRLF.
{ printf '\xef\xbb\xbf'; sed "s/@VERSION@/$VERSION/" "$HERE/README.txt"; } | sed 's/$/\r/' > "$STAGE/README.txt"
sed 's/$/\r/' "$HERE/debug-run.bat" > "$STAGE/debug-run.bat"

ZIP="$OUT/$NAME.zip"
rm -f "$ZIP"
python3 - "$WORK/stage" "$NAME" "$ZIP" <<'PY'
import os, sys, zipfile
root, name, out = sys.argv[1:]
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    for d, dirs, files in os.walk(os.path.join(root, name)):
        dirs.sort()
        for f in sorted(files):
            p = os.path.join(d, f)
            z.write(p, os.path.relpath(p, root))
PY
echo "만들었어요: $ZIP ($(du -h "$ZIP" | cut -f1))"
