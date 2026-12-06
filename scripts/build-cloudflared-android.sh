#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC="${CLOUDFLARED_SOURCE_DIR:-$ROOT/vendor/cloudflared}"
NDK_VERSION="${ANDROID_NDK_VERSION:-27.2.12479018}"
ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"

if [[ ! -f "$SRC/cmd/cloudflared/main.go" ]]; then
  echo "Missing Cloudflare source at $SRC. Set CLOUDFLARED_SOURCE_DIR or checkout cloudflare/cloudflared there." >&2
  exit 2
fi
if [[ -z "$ANDROID_HOME" || ! -d "$ANDROID_HOME/ndk/$NDK_VERSION" ]]; then
  echo "Android NDK $NDK_VERSION not found under ANDROID_HOME=$ANDROID_HOME" >&2
  exit 2
fi
HOST_TAG="linux-x86_64"
TOOLCHAIN="$ANDROID_HOME/ndk/$NDK_VERSION/toolchains/llvm/prebuilt/$HOST_TAG/bin"
CC="$TOOLCHAIN/aarch64-linux-android24-clang"
if [[ ! -x "$CC" ]]; then
  echo "Missing Android ARM64 compiler: $CC" >&2
  exit 2
fi

OUT="$ROOT/app/src/main/jniLibs/arm64-v8a/libcloudflared.so"
mkdir -p "$(dirname "$OUT")"
echo "Compiling Cloudflare cloudflared for Android arm64-v8a"
(
  cd "$SRC"
  CGO_ENABLED=1 GOOS=android GOARCH=arm64 CC="$CC" \
    go build -tags android -trimpath \
    -ldflags='-s -w -extldflags=-Wl,-z,max-page-size=16384' \
    -o "$OUT" ./cmd/cloudflared
)
chmod 755 "$OUT"
echo "Built $OUT ($(du -h "$OUT" | cut -f1))"
