#!/usr/bin/env bash
# 리눅스(Ubuntu 24.04)에서 윈도우용 실행 파일을 만든다. 필요: apt install gcc-mingw-w64-x86-64
# 어디서 만들어도 똑같은 파일이 나오도록 경로와 시각을 지운다.
set -euo pipefail
cd "$(dirname "$0")"
target=x86_64-pc-windows-gnu
export CARGO_INCREMENTAL=0
export RUSTFLAGS="--remap-path-prefix=${CARGO_HOME:-$HOME/.cargo}=/cargo --remap-path-prefix=$(rustc --print sysroot)=/rust --remap-path-prefix=$PWD=/src -Clink-arg=-Wl,--no-insert-timestamp"
cargo build --release --locked --target $target --bins
mkdir -p dist/program dist/test
cp target/$target/release/window-zones.exe "dist/program/창맞춤.exe"
cp README.md "dist/program/사용설명서.txt"
cargo test --release --locked --target $target --test windows_drag --no-run
find target/$target/release -name 'windows_drag*.exe' -printf '%T@ %p\n' | sort -rn | head -1 | cut -d' ' -f2- | xargs -I{} cp {} dist/test/drag.exe
sha256sum "dist/program/창맞춤.exe"
