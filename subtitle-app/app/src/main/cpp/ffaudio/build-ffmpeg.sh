#!/usr/bin/env bash
# 앱 안의 FFmpeg(LGPL)를 안드로이드 arm64로 만든다.
#  - 공유 라이브러리(libavcodec.so 등): 소리 꺼내기 JNI(ffaudio)와 ffmpeg 프로그램이 함께 쓴다.
#  - ffmpeg 프로그램: 형식 변환·업스케일·재생용 MP4 만들기를 따로 된 프로세스로 돌린다(앱에는 libffmpeg.so 이름으로 넣는다).
#  - 동영상 압축은 휴대폰의 MediaCodec(하드웨어) 인코더를 NDK로 쓴다(H.264·HEVC·VP8·VP9·MPEG-4). MP3는 LAME.
#  GPL 부분(x264 등)은 넣지 않는다.
#
# 쓰는 법: build-ffmpeg.sh <NDK 경로> <결과 폴더>
#   결과: <결과 폴더>/include, lib/*.so, bin/ffmpeg
# 소스는 <결과 폴더>/../src 에 내려받아 두고(SHA-256 확인) 다음부터 다시 쓴다.
set -euo pipefail

NDK="$1"
OUT="$2"
VERSION="7.1.1"
SHA256="733984395e0dbbe5c046abda2dc49a5544e7e0e1e2366bba849222ae9e3a03b1"
LAME_VERSION="3.100"
LAME_SHA256="ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e"
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_ID="3"   # 설정을 바꾸면 올린다(다시 빌드).
API=26
FF_URLS=(
  "https://ffmpeg.org/releases/ffmpeg-${VERSION}.tar.xz"
  "http://archive.ubuntu.com/ubuntu/pool/universe/f/ffmpeg/ffmpeg_${VERSION}.orig.tar.xz"
)
LAME_URLS=(
  "https://sourceforge.net/projects/lame/files/lame/${LAME_VERSION}/lame-${LAME_VERSION}.tar.gz/download"
)

STAMP="$OUT/.stamp-$VERSION-$BUILD_ID"
if [ -f "$STAMP" ] && [ -f "$OUT/bin/ffmpeg" ]; then
  echo "FFmpeg $VERSION ($BUILD_ID) already built in $OUT"
  exit 0
fi

SRC_DIR="$(dirname "$OUT")/src"
mkdir -p "$SRC_DIR"

fetch() { # fetch <파일> <sha256> <url...>
  local file="$1" sum="$2"
  shift 2
  if [ -f "$file" ] && echo "$sum  $file" | sha256sum -c --quiet - 2>/dev/null; then return 0; fi
  rm -f "$file"
  for url in "$@"; do
    echo "Downloading $url"
    if curl -fsSL --retry 3 -o "$file.part" "$url"; then mv "$file.part" "$file"; break; fi
  done
  [ -f "$file" ] || { echo "download failed: $file" >&2; exit 1; }
  echo "$sum  $file" | sha256sum -c - || { rm -f "$file"; exit 1; }
}

FF_TAR="$SRC_DIR/ffmpeg-$VERSION.tar.xz"
LAME_TAR="$SRC_DIR/lame-$LAME_VERSION.tar.gz"
fetch "$FF_TAR" "$SHA256" "${FF_URLS[@]}"
fetch "$LAME_TAR" "$LAME_SHA256" "${LAME_URLS[@]}"

TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
[ -d "$TC" ] || TC="$NDK/toolchains/llvm/prebuilt/darwin-x86_64"
CC="$TC/bin/aarch64-linux-android$API-clang"
rm -rf "$OUT"
mkdir -p "$OUT"

# ---- LAME (정적, MP3 인코더) ----
DEPS="$SRC_DIR/deps-arm64"
rm -rf "$DEPS" "$SRC_DIR/lame-$LAME_VERSION"
tar xf "$LAME_TAR" -C "$SRC_DIR"
(
  cd "$SRC_DIR/lame-$LAME_VERSION"
  # lame 3.100의 심볼 목록에 없는 함수가 있어 링크가 깨지는 알려진 문제.
  sed -i.bak '/lame_init_old/d' include/libmp3lame.sym
  CC="$CC" AR="$TC/bin/llvm-ar" RANLIB="$TC/bin/llvm-ranlib" CFLAGS="-O2 -fPIC" \
    ./configure --host=aarch64-linux-android --prefix="$DEPS" --enable-static --disable-shared \
    --disable-frontend --disable-decoder --disable-gtktest >/dev/null
  make -j"$(nproc)" >/dev/null
  make install >/dev/null
)
rm -rf "$SRC_DIR/lame-$LAME_VERSION"

# ---- FFmpeg ----
WORK="$SRC_DIR/ffmpeg-$VERSION"
rm -rf "$WORK"
tar xf "$FF_TAR" -C "$SRC_DIR"
cd "$WORK"
# 따로 실행하는 ffmpeg에서도 하드웨어 인코더가 되게 바인더 스레드 풀을 켠다(까닭은 ffbinder.c).
cat "$SCRIPT_DIR/ffbinder.c" >> fftools/ffmpeg.c

VIDEO_DECODERS="h264,hevc,mpeg4,msmpeg4v1,msmpeg4v2,msmpeg4v3,wmv1,wmv2,wmv3,wmv3image,vc1,vc1image,mpeg1video,mpeg2video,\
mjpeg,mjpegb,vp6,vp6a,vp6f,vp8,vp9,theora,flv,h263,h263p,h261,rv10,rv20,rv30,rv40,cinepak,indeo2,indeo3,indeo4,indeo5,svq1,svq3,\
dvvideo,prores,png,rawvideo,huffyuv,ffv1,msvideo1,qtrle,mpeg4,wmv3,flashsv,flashsv2,vp5,vp7,dirac,snow,utvideo,magicyuv"
AUDIO_DECODERS="wmav1,wmav2,wmapro,wmavoice,wmalossless,aac,aac_latm,mp1,mp2,mp3,mp3float,ac3,eac3,dca,flac,vorbis,opus,alac,truehd,mlp,\
cook,atrac3,atrac3p,ra_144,ra_288,ralf,sipr,amrnb,amrwb,nellymoser,qdm2,gsm,gsm_ms,speex,ape,tta,wavpack,pcm_*,adpcm_*"
ENCODERS="h264_mediacodec,hevc_mediacodec,vp8_mediacodec,vp9_mediacodec,mpeg4_mediacodec,mpeg4,aac,libmp3lame,flac,opus,pcm_s16le,pcm_s24le"
MUXERS="mp4,mov,ipod,matroska,webm,avi,mp3,wav,flac,ogg,opus,adts,null"
DEMUXERS="asf,avi,matroska,mov,flv,mpegps,mpegts,mpegvideo,m4v,h264,hevc,wav,rm,ogg,mp3,aac,ac3,eac3,dts,flac,amr,w64,dv,mxf,\
mjpeg,ivf,nut,swf,ape,tta,wv,aiff,caf,gxf,vc1,yuv4mpegpipe,bink"
PARSERS="h264,hevc,mpeg4video,mpegvideo,vc1,vp8,vp9,mjpeg,h263,h261,dirac,aac,aac_latm,mpegaudio,ac3,dca,flac,vorbis,opus,mlp,cook,gsm"
BSFS="h264_mp4toannexb,hevc_mp4toannexb,aac_adtstoasc,vp9_superframe,vp9_superframe_split,extract_extradata,h264_metadata,hevc_metadata,null,mpeg4_unpack_bframes"
FILTERS="scale,unsharp,format,aformat,aresample,anull,null,pad,setsar,setdar,fps,transpose,hflip,vflip,crop,copy,pan,\
volume,atrim,trim,asetpts,setpts,apad,channelmap"

./configure \
  --prefix="$OUT" \
  --target-os=android --arch=aarch64 --cpu=armv8-a --enable-cross-compile \
  --cc="$CC" --cxx="$TC/bin/aarch64-linux-android$API-clang++" \
  --ar="$TC/bin/llvm-ar" --nm="$TC/bin/llvm-nm" --ranlib="$TC/bin/llvm-ranlib" --strip="$TC/bin/llvm-strip" \
  --sysroot="$TC/sysroot" \
  --enable-pic --enable-shared --disable-static \
  --disable-doc --disable-debug --disable-ffplay --disable-ffprobe --enable-ffmpeg \
  --disable-avdevice --disable-postproc \
  --disable-network --disable-autodetect --disable-everything \
  --enable-jni --enable-mediacodec --enable-libmp3lame \
  --enable-protocol=file,pipe \
  --enable-demuxer="$DEMUXERS" --enable-muxer="$MUXERS" \
  --enable-decoder="$VIDEO_DECODERS,$AUDIO_DECODERS" --enable-encoder="$ENCODERS" \
  --enable-parser="$PARSERS" --enable-bsf="$BSFS" \
  --enable-filter="$FILTERS" \
  --extra-cflags="-O2 -ffunction-sections -fdata-sections -I$DEPS/include" \
  --extra-ldflags="-L$DEPS/lib -Wl,--gc-sections" \
  --extra-libs="-lmediandk"
make -j"$(nproc)"
make install
"$TC/bin/llvm-strip" --strip-unneeded "$OUT"/lib/*.so "$OUT/bin/ffmpeg"
touch "$STAMP"
rm -rf "$WORK" "$DEPS"
