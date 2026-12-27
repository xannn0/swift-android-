#!/usr/bin/env bash
# Builds the C layer for arm64-v8a with the Android NDK and puts it where Gradle packages it.
# Usage: native/build.sh   (needs ANDROID_NDK_HOME)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
ndk="${ANDROID_NDK_HOME:?ANDROID_NDK_HOME is not set}"
cc="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang"
out="$here/../app/src/main/jniLibs/arm64-v8a"
mkdir -p "$out"
"$cc" -shared -fPIC -O2 -Wall -Wl,--build-id=none -Wl,-z,max-page-size=16384 \
  -o "$out/libswiftnative.so" "$here"/*.c -ldl -llog -lEGL -lGLESv2 -landroid
echo "built $out/libswiftnative.so"
