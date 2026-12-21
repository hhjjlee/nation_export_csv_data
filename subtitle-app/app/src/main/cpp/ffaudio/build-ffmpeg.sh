#!/usr/bin/env bash
# 소리 꺼내기용 작은 FFmpeg(LGPL, 소리만)를 안드로이드 arm64 정적 라이브러리로 만든다.
# 기본 디코더·Media3가 못 여는 형식(WMV/ASF의 WMA 등)을 위한 마지막 방법이다. 동영상 디코더·인코더·네트워크는 넣지 않는다.
#
# 쓰는 법: build-ffmpeg.sh <NDK 경로> <결과 폴더>
#   결과: <결과 폴더>/include, <결과 폴더>/lib/libavformat.a·libavcodec.a·libswresample.a·libavutil.a
# 소스는 <결과 폴더>/../src 에 내려받아 두고(SHA-256 확인) 다음부터 다시 쓴다.
set -euo pipefail

NDK="$1"
OUT="$2"
VERSION="7.1.1"
SHA256="733984395e0dbbe5c046abda2dc49a5544e7e0e1e2366bba849222ae9e3a03b1"
API=26
URLS=(
  "https://ffmpeg.org/releases/ffmpeg-${VERSION}.tar.xz"
  "http://archive.ubuntu.com/ubuntu/pool/universe/f/ffmpeg/ffmpeg_${VERSION}.orig.tar.xz"
)

if [ -f "$OUT/lib/libavformat.a" ] && [ -f "$OUT/.stamp-$VERSION" ]; then
  echo "FFmpeg $VERSION already built in $OUT"
  exit 0
fi

SRC_DIR="$(dirname "$OUT")/src"
TARBALL="$SRC_DIR/ffmpeg-$VERSION.tar.xz"
mkdir -p "$SRC_DIR"
if [ ! -f "$TARBALL" ] || ! echo "$SHA256  $TARBALL" | sha256sum -c --quiet - 2>/dev/null; then
  rm -f "$TARBALL"
  for url in "${URLS[@]}"; do
    echo "Downloading $url"
    if curl -fsSL --retry 3 -o "$TARBALL.part" "$url"; then
      mv "$TARBALL.part" "$TARBALL"
      break
    fi
  done
  [ -f "$TARBALL" ] || { echo "FFmpeg source download failed" >&2; exit 1; }
  echo "$SHA256  $TARBALL" | sha256sum -c - || { rm -f "$TARBALL"; exit 1; }
fi

WORK="$SRC_DIR/ffmpeg-$VERSION"
rm -rf "$WORK"
tar xf "$TARBALL" -C "$SRC_DIR"

TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
[ -d "$TC" ] || TC="$NDK/toolchains/llvm/prebuilt/darwin-x86_64"

cd "$WORK"
./configure \
  --prefix="$OUT" \
  --target-os=android --arch=aarch64 --cpu=armv8-a --enable-cross-compile \
  --cc="$TC/bin/aarch64-linux-android$API-clang" \
  --cxx="$TC/bin/aarch64-linux-android$API-clang++" \
  --ar="$TC/bin/llvm-ar" --nm="$TC/bin/llvm-nm" --ranlib="$TC/bin/llvm-ranlib" --strip="$TC/bin/llvm-strip" \
  --sysroot="$TC/sysroot" \
  --enable-pic --enable-static --disable-shared \
  --disable-programs --disable-doc --disable-debug \
  --disable-avdevice --disable-avfilter --disable-swscale --disable-postproc \
  --disable-network --disable-autodetect --disable-everything \
  --enable-protocol=file \
  --enable-demuxer=asf,avi,matroska,mov,flv,mpegps,mpegts,wav,rm,ogg,mp3,aac,ac3,eac3,dts,flac,amr,w64 \
  --enable-decoder='wmav1,wmav2,wmapro,wmavoice,wmalossless,aac,aac_latm,mp1,mp2,mp3,ac3,eac3,dca,flac,vorbis,opus,alac,truehd,mlp,cook,atrac3,amrnb,amrwb,pcm_*,adpcm_*' \
  --enable-parser=aac,aac_latm,mpegaudio,ac3,dca,flac,vorbis,opus,mlp \
  --extra-cflags="-O2 -ffunction-sections -fdata-sections"
make -j"$(nproc)"
make install
touch "$OUT/.stamp-$VERSION"
rm -rf "$WORK"
