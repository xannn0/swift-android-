#!/usr/bin/env bash
# Builds the C layer for arm64-v8a with the Android NDK and puts it where Gradle packages it.
# Usage: native/build.sh   (needs ANDROID_NDK_HOME)
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
ndk="${ANDROID_NDK_HOME:?ANDROID_NDK_HOME is not set}"
cc="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang"
out="$here/../app/src/main/jniLibs/arm64-v8a"
mkdir -p "$out"
flags=(-shared -fPIC -O2 -Wall -Wl,--build-id=none -Wl,-z,max-page-size=16384)
# libswiftnative.so: the app's own C layer. libpojavexec.so: the window/GL library the patched LWJGL loads by name.
"$cc" "${flags[@]}" -o "$out/libswiftnative.so" "$here/swiftnative.c" "$here/render_probe.c" -ldl -llog -lEGL -lGLESv2 -landroid
"$cc" "${flags[@]}" -o "$out/libpojavexec.so" "$here/pojavexec.c" -ldl -llog -lEGL -lGLESv3 -landroid
# Java 25's libjvm.so links against the C++ runtime, which Android doesn't provide to apps. Ship the NDK's copy.
cp "$ndk/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$out/libc++_shared.so"
echo "built $out/libswiftnative.so and libpojavexec.so"
