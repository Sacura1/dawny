#!/usr/bin/env bash
# Builds libdawny_nym.so for Android and copies it into the app's jniLibs.
# Usage: ./build-android.sh [x86_64|arm64|all]   (default: all)
# Needs ANDROID_NDK (or ANDROID_NDK_HOME) pointing at an NDK, and the Rust targets
# aarch64-linux-android / x86_64-linux-android installed.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
API=28

case "$(uname -s)" in
  Linux*)  HOST=linux-x86_64;  EXT="" ;;
  Darwin*) HOST=darwin-x86_64; EXT="" ;;
  *)       HOST=windows-x86_64; EXT=".cmd"
           # Local Windows toolchain locations for this machine.
           SDK="${ANDROID_SDK:-C:/SSD-Recovery/Sacura-20261027-100646/AppData/Local/Android/Sdk}"
           ANDROID_NDK="${ANDROID_NDK:-$SDK/ndk/28.2.13676358}"
           export PATH="/c/Users/HP/All files/.cargo/bin:$PATH"
           export RUSTUP_HOME="${RUSTUP_HOME:-C:\\SSD-Recovery\\Sacura-20261027-100646\\.rustup}"
           export CARGO_HOME="${CARGO_HOME:-C:\\Users\\HP\\All files\\.cargo}"
           # Nym's storage crates check their SQL at build time against sqlite://$OUT_DIR/....
           # A Windows path with backslashes after "C:" doesn't parse as a URL; forward
           # slashes do, and SQLite still opens the file.
           export CARGO_TARGET_DIR="${CARGO_TARGET_DIR:-$(cygpath -m "$HERE/target")}" ;;
esac
NDK="${ANDROID_NDK:-${ANDROID_NDK_HOME:?set ANDROID_NDK to your NDK directory}}"
TC="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
AR_BIN="$TC/llvm-ar$([ -n "$EXT" ] && echo .exe || true)"

build() {
  local triple="$1" abi="$2"
  local var="${triple//-/_}"
  local upper
  upper="$(echo "$var" | tr '[:lower:]' '[:upper:]')"
  export "CC_${var}=$TC/${triple}${API}-clang${EXT}"
  export "CXX_${var}=$TC/${triple}${API}-clang++${EXT}"
  export "AR_${var}=$AR_BIN"
  export "CARGO_TARGET_${upper}_LINKER=$TC/${triple}${API}-clang${EXT}"
  (cd "$HERE" && cargo build --release --target "$triple")
  mkdir -p "$HERE/../app/src/main/jniLibs/$abi"
  cp "${CARGO_TARGET_DIR:-$HERE/target}/$triple/release/libdawny_nym.so" "$HERE/../app/src/main/jniLibs/$abi/"
  echo "built $abi: $(du -h "$HERE/../app/src/main/jniLibs/$abi/libdawny_nym.so" | cut -f1)"
}

case "${1:-all}" in
  x86_64) build x86_64-linux-android x86_64 ;;
  arm64)  build aarch64-linux-android arm64-v8a ;;
  all)    build aarch64-linux-android arm64-v8a
          build x86_64-linux-android x86_64 ;;
esac
